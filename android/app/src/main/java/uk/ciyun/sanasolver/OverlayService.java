package uk.ciyun.sanasolver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 懸浮窗：可拖曳雲朵泡泡，點開緊湊面板（可切小/中），分頁切換
 * 「破譯助手」（建議、截圖 OCR、手動紀錄）與「珍寶試算」（單池歐非計算、截圖識別彙總句）。
 *
 * 重點設計（1.0.2）：
 * - FLAG_NOT_FOCUSABLE：不搶輸入焦點，其他 App 的系統鍵盤可正常開啟；
 *   面板手動輸入改用內建數字小鍵盤，不依賴系統 IME。
 * - 泡泡與面板標題列可拖曳移動，位置夾在螢幕內並記住。
 * - 截圖識別前先隱藏整個懸浮窗、等新幀再 OCR，避免擋住紀錄/截到自己。
 */
public class OverlayService extends Service implements AppState.Listener,
        CaptureService.StateListener, LuckState.Listener {

    private WindowManager wm;
    private View rootView;
    private WindowManager.LayoutParams params;
    private LinearLayout bubbleLayout;
    private TextView bubbleView;
    private LinearLayout panelLayout;
    private TextView panelResult;
    private LinearLayout historyContainer;
    private LinearLayout titleRow;
    private LinearLayout tabRow;
    private ScrollView solverScroll;
    private LinearLayout luckPage;
    private LinearLayout luckCaptureWarningLayout;
    private LinearLayout ocrContainer;
    private LinearLayout keypadLayout;
    private Button sizeBtn;
    private LinearLayout settingsLayout;
    private Button settingsBtn;
    private final Button[] digitBtns = new Button[4]; // 3/4/5/6 位
    private Button repeatBtn;
    private Button leadingZeroBtn;
    private TextView settingsNotice;
    private LinearLayout captureWarningLayout;
    // 分頁與珍寶試算
    private Button tabSolverBtn;
    private Button tabLuckBtn;
    private LinearLayout solverPage;
    private ScrollView luckScroll;
    private final Button[] luckPoolBtns = new Button[LuckCalculator.POOL_IDS.length];
    private final TextView[] luckFields = new TextView[LuckState.FIELD_COUNT];
    private int luckActiveField = LuckState.F_N;
    private Button luckNrBtn;
    private Button luckCsBtn;
    private Button luckCaBtn;
    private TextView luckResultText;
    private LinearLayout luckOcrContainer;
    private LuckOcrParser.Result luckPending = null;
    private String luckOcrMessage = null;
    private String luckOcrRaw = null;
    private TextRecognizer chineseRecognizer;

    // 手動輸入欄位（TextView + 內建鍵盤，不用 EditText）
    private TextView guessField, aField, bField;
    private String guessText = "", aText = "", bText = "";
    private int activeField = 0; // 0=猜測 1=A 2=B

    private boolean smallMode = true;
    // OCR 待確認紀錄（1.0.6）：多次識別累積合併不覆蓋，套用/取消清空才歸零；
    // 只放「新紀錄」（已套用的在識別時就略過並計數）
    private final List<Solver.Record> pendingRecords = new ArrayList<>();
    private final Set<String> pendingConflicts = new HashSet<>();
    private String lastOcrDebug = null;
    private String lastOcrRaw = null;
    private int lastSkippedExisting = 0;
    private int lastNewAdded = 0;
    private int lastUnionCount = 0;
    private TextRecognizer recognizer;
    // Messenger 式拖曳刪除：拖曳時底部中央出現刪除目標，拖進吸附半徑放開才結束進程
    private LinearLayout deleteTargetView;
    private TextView deleteTargetIcon;
    private boolean deleteTargetShown = false;
    private boolean deleteArmed = false;
    private boolean dragRelaxedBottom = false;
    private int deleteCenterX = -1, deleteCenterY = -1;
    private static final int DELETE_SNAP_RADIUS_DP = 72;
    private static final int DELETE_ICON_DP = 56;
    private static final int DELETE_LABEL_DP = 18;
    private static final int DELETE_BOTTOM_MARGIN_DP = 24;
    private static volatile boolean running = false;
    private static volatile String lastError = null;

    public static boolean isRunning() { return running; }
    public static String lastError() { return lastError; }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            startForegroundWithNotification();
            AppState.get().init(this);
            LuckState.get().init(this);
            AppState.get().addListener(this);
            LuckState.get().addListener(this);
            CaptureService.addStateListener(this);
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            SharedPreferences p = getSharedPreferences("sana_solver", MODE_PRIVATE);
            smallMode = p.getBoolean("overlay_small", true);
            buildViews(p.getInt("overlay_x", dp(16)), p.getInt("overlay_y", dp(120)));
            running = true;
            lastError = null;
            toast("懸浮窗已開啟，點雲朵展開、拖曳可移動、拖到底部中央放開可關閉");
        } catch (Throwable t) {
            running = false;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            toast("懸浮窗開啟失敗：" + lastError);
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (rootView != null) rootView.setVisibility(View.VISIBLE);
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 轉向後螢幕高改變：等新尺寸生效再重算面板高度並夾回螢幕內，
        // 否則直向算好的捲動區高度在橫向會讓面板底部伸出螢幕外捲不到底
        if (rootView != null) {
            rootView.post(() -> {
                applyPanelSize();
                clampToScreen();
                savePosition();
            });
        }
    }

    private void startForegroundWithNotification() {
        String channelId = "sana_solver_overlay";
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "懸浮窗", NotificationManager.IMPORTANCE_LOW));
        }
        Notification notification = new Notification.Builder(this, channelId)
                .setContentTitle("紗奈解題助手")
                .setContentText("懸浮窗運行中，點雲朵展開解題面板")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(2, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(2, notification);
        }
    }

    private GradientDrawable roundedBg(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private TextView label(String text, int sizeSp, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setFocusable(false);
        return t;
    }

    private Button smallButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setFocusable(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(8), 0, dp(8), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        lp.setMargins(dp(3), dp(2), dp(3), dp(2));
        b.setLayoutParams(lp);
        return b;
    }


    /** 橫排按鈕/欄位間距：左右各 3dp，相鄰間隔約 6dp，不黏在一起。 */
    private LinearLayout.LayoutParams spacedLp(int heightDp, float weight) {
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(0, dp(heightDp), weight);
        lp.setMargins(dp(3), dp(2), dp(3), dp(2));
        return lp;
    }

    private LinearLayout buildCaptureWarning() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundedBg(0xFF4A2626, 10));
        box.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.setMargins(dp(3), dp(2), dp(3), dp(2));
        box.setLayoutParams(boxLp);
        box.addView(label(
                "螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕",
                13, 0xFFFFC9C9));
        Button reauthBtn = smallButton("回主程式重新授權");
        reauthBtn.setOnClickListener(v -> openMainForCapture());
        box.addView(reauthBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));
        box.setVisibility(View.GONE);
        return box;
    }

    private void buildViews(int startX, int startY) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusable(false);

        // 雲朵泡泡（拖曳移動、輕點展開）
        bubbleLayout = new LinearLayout(this);
        bubbleView = label("☁️", 22, Color.WHITE);
        bubbleView.setGravity(Gravity.CENTER);
        bubbleView.setBackground(roundedBg(0xE67C6BD9, 24));
        bubbleLayout.addView(bubbleView, new LinearLayout.LayoutParams(dp(48), dp(48)));
        bubbleView.setOnTouchListener(new DragListener(() -> setPanelVisible(true)));
        root.addView(bubbleLayout);

        // 面板
        panelLayout = new LinearLayout(this);
        panelLayout.setOrientation(LinearLayout.VERTICAL);
        panelLayout.setBackground(roundedBg(0xF21E1E2E, 14));
        panelLayout.setPadding(dp(10), dp(8), dp(10), dp(8));
        panelLayout.setVisibility(View.GONE);

        // 標題列（可拖曳）
        titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("☁️ 紗奈助手", 15, Color.WHITE);
        title.setPadding(0, dp(6), 0, dp(6));
        title.setOnTouchListener(new DragListener(null));
        titleRow.setOnTouchListener(new DragListener(null));
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        sizeBtn = smallButton(smallMode ? "放大" : "縮小");
        sizeBtn.setOnClickListener(v -> {
            smallMode = !smallMode;
            getSharedPreferences("sana_solver", MODE_PRIVATE).edit()
                    .putBoolean("overlay_small", smallMode).apply();
            applyPanelSize();
        });
        titleRow.addView(sizeBtn);
        Button collapseBtn = smallButton("收合");
        collapseBtn.setOnClickListener(v -> setPanelVisible(false));
        titleRow.addView(collapseBtn);
        // 關閉改 Messenger 式拖曳刪除（拖到底部中央放開），標題列不再放 ✕
        panelLayout.addView(titleRow);

        // 分頁切換（與主畫面共用，記住上次停留分頁）
        tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabSolverBtn = smallButton("破譯助手");
        tabSolverBtn.setOnClickListener(v -> LuckState.get().setTab(LuckState.TAB_SOLVER));
        tabRow.addView(tabSolverBtn, spacedLp(34, 1));
        tabLuckBtn = smallButton("珍寶試算");
        tabLuckBtn.setOnClickListener(v -> LuckState.get().setTab(LuckState.TAB_LUCK));
        tabRow.addView(tabLuckBtn, spacedLp(34, 1));
        panelLayout.addView(tabRow);

        // 破譯助手分頁（擷取失效警告與鍵盤為兩分頁共用，放在分頁容器外）
        solverPage = new LinearLayout(this);
        solverPage.setOrientation(LinearLayout.VERTICAL);

        panelResult = label("", 14, 0xFFFFD479);
        panelResult.setPadding(0, dp(2), 0, dp(2));
        solverPage.addView(panelResult);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button ocrBtn = smallButton("📷 識別");
        ocrBtn.setOnClickListener(v -> runOcr());
        actionRow.addView(ocrBtn, spacedLp(34, 1.15f));
        Button clearBtn = smallButton("清空");
        clearBtn.setOnClickListener(v -> {
            // 新的一局：已套用與待確認一起清，避免舊待確認套到新局
            clearPending();
            AppState.get().clearHistory();
            refresh();
        });
        actionRow.addView(clearBtn, spacedLp(34, 0.85f));
        settingsBtn = smallButton("⚙ 設定");
        settingsBtn.setOnClickListener(v -> {
            boolean show = settingsLayout.getVisibility() != View.VISIBLE;
            settingsLayout.setVisibility(show ? View.VISIBLE : View.GONE);
            settingsBtn.setText(show ? "⚙ 收起" : "⚙ 設定");
            applyPanelSize();
        });
        actionRow.addView(settingsBtn, spacedLp(34, 1f));
        solverPage.addView(actionRow);

        // 螢幕擷取失效警告（1.0.7）：單一 App 授權切換後失效時顯示，
        // 與主畫面卡片同步，不再只跳 Toast 讓使用者猜。
        // 警告放在各分頁捲動區內（兩分頁各一份）：橫向＋鍵盤開啟時
        // 固定區只剩標題/分頁/鍵盤，面板總高才壓得進螢幕，警告捲上去就看得到
        captureWarningLayout = buildCaptureWarning();
        solverPage.addView(captureWarningLayout, 0);

        // 緊湊設定列（預設收合）：位數 / 可否重複 / 首位可否 0，
        // 直接改 AppState，與主畫面同步並持久化，不用回主畫面。
        settingsLayout = buildSettingsLayout();
        settingsLayout.setVisibility(View.GONE);
        solverPage.addView(settingsLayout);

        // OCR 確認區
        ocrContainer = new LinearLayout(this);
        ocrContainer.setOrientation(LinearLayout.VERTICAL);
        solverPage.addView(ocrContainer);

        // 手動新增（點欄位用內建鍵盤輸入）
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        guessField = inputField(0);
        aField = inputField(1);
        bField = inputField(2);
        addRow.addView(guessField, spacedLp(38, 2.2f));
        addRow.addView(aField, spacedLp(38, 1f));
        addRow.addView(bField, spacedLp(38, 1f));
        Button addBtn = smallButton("新增");
        addBtn.setOnClickListener(v -> manualAdd());
        addRow.addView(addBtn);
        solverPage.addView(addRow);

        // 歷史紀錄（點 ✕ 刪除）：整頁捲動，不再巢狀捲動區，
        // 橫向鍵盤開啟時固定內容也捲得到，不會被擠出螢幕
        historyContainer = new LinearLayout(this);
        historyContainer.setOrientation(LinearLayout.VERTICAL);
        historyContainer.setPadding(0, 0, 0, dp(4));
        solverPage.addView(historyContainer);
        solverPage.setPadding(0, 0, 0, dp(12));
        solverScroll = new ScrollView(this);
        solverScroll.setClipToPadding(false);
        solverScroll.addView(solverPage);
        panelLayout.addView(solverScroll);

        // 珍寶試算分頁（可捲動，橫向/小面板不塞爆）
        luckPage = buildLuckPage();
        luckCaptureWarningLayout = buildCaptureWarning();
        luckPage.addView(luckCaptureWarningLayout, 0);
        luckScroll = new ScrollView(this);
        luckScroll.setClipToPadding(false);
        luckScroll.addView(luckPage);
        panelLayout.addView(luckScroll);

        // 內建數字鍵盤（兩分頁共用，不搶焦點）
        keypadLayout = buildKeypad();
        keypadLayout.setVisibility(View.GONE);
        panelLayout.addView(keypadLayout);

        root.addView(panelLayout);

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                // NOT_FOCUSABLE：不搶焦點，其他 App 鍵盤正常；面板輸入用內建鍵盤
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = startX;
        params.y = startY;

        rootView = root;
        wm.addView(rootView, params);
        applyPanelSize();
        refresh();
        refreshFields();
        refreshLuckOverlay();
        clampToScreen();
    }

    private TextView inputField(int index) {
        TextView t = label("", 15, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundedBg(0xFF2E2E44, 8));
        LinearLayout.LayoutParams lp = spacedLp(38, 1f);
        lp.setMargins(dp(3), dp(2), dp(3), dp(2));
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            activeField = index;
            keypadLayout.setVisibility(View.VISIBLE);
            applyPanelSize();
            refreshFields();
            clampToScreen();
        });
        return t;
    }

    private LinearLayout buildKeypad() {
        LinearLayout pad = new LinearLayout(this);
        pad.setOrientation(LinearLayout.VERTICAL);
        String[][] rows = {
                {"1", "2", "3"},
                {"4", "5", "6"},
                {"7", "8", "9"},
                {"⌫", "0", "收起"},
        };
        for (String[] rowKeys : rows) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (String key : rowKeys) {
                Button b = smallButton(key);
                b.setTextSize(15);
                LinearLayout.LayoutParams lp = spacedLp(40, 1f);
                lp.setMargins(dp(3), dp(2), dp(3), dp(2));
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> onKeypadKey(key));
                row.addView(b);
            }
            pad.addView(row);
        }
        return pad;
    }

    private void onKeypadKey(String key) {
        if (LuckState.get().tab == LuckState.TAB_LUCK) {
            onLuckKeypadKey(key);
            return;
        }
        int digits = AppState.get().digits;
        if ("收起".equals(key)) {
            keypadLayout.setVisibility(View.GONE);
            applyPanelSize();
            refreshFields();
            refreshLuckOverlay();
            return;
        }
        if ("⌫".equals(key)) {
            if (activeField == 0 && !guessText.isEmpty())
                guessText = guessText.substring(0, guessText.length() - 1);
            else if (activeField == 1 && !aText.isEmpty()) aText = "";
            else if (activeField == 2 && !bText.isEmpty()) bText = "";
            else if (activeField > 0) activeField--;
            refreshFields();
            return;
        }
        // 數字鍵
        if (activeField == 0) {
            if (guessText.length() < digits) guessText += key;
            if (guessText.length() >= digits) activeField = 1;
        } else if (activeField == 1) {
            aText = key;
            activeField = 2;
        } else {
            bText = key;
        }
        refreshFields();
    }

    private void refreshFields() {
        setFieldText(guessField, guessText, "猜測", 0);
        setFieldText(aField, aText, "A", 1);
        setFieldText(bField, bText, "B", 2);
    }

    private void setFieldText(TextView field, String value, String hint, int index) {
        boolean active = activeField == index
                && keypadLayout != null && keypadLayout.getVisibility() == View.VISIBLE;
        field.setText(value.isEmpty() ? hint : value);
        field.setTextColor(value.isEmpty() ? 0xFF9A9AB0 : Color.WHITE);
        field.setBackground(roundedBg(active ? 0xFF4A3F7A : 0xFF2E2E44, 8));
    }

    private int screenHeightPx() {
        if (wm == null) return dp(640);
        if (Build.VERSION.SDK_INT >= 30) {
            return wm.getCurrentWindowMetrics().getBounds().height();
        }
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return m.heightPixels;
    }

    /** 量測 view 在指定寬度下的高度（含 layout margins）；GONE 回 0。 */
    private int measureHeightPx(View v, int widthPx) {
        if (v == null || v.getVisibility() == View.GONE) return 0;
        int wSpec = View.MeasureSpec.makeMeasureSpec(
                Math.max(1, widthPx), View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(
                0, View.MeasureSpec.UNSPECIFIED);
        v.measure(wSpec, hSpec);
        int h = v.getMeasuredHeight();
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
            android.view.ViewGroup.MarginLayoutParams mlp =
                    (android.view.ViewGroup.MarginLayoutParams) lp;
            h += mlp.topMargin + mlp.bottomMargin;
        }
        return h;
    }

    /**
     * 面板高度依目前螢幕高計算（轉向、鍵盤、設定/警告顯示、切分頁都重算）：
     * 固定區（面板 padding＋標題列＋分頁列＋鍵盤，皆實測）＋捲動區
     * 不得超過螢幕高減 dp(8) 邊距。捲動區高度＝期望值與可用高度取小；
     * 可用高度低於下限 dp(120) 時以不超螢幕為優先（橫向開鍵盤時
     * 捲動區會變矮，但整頁可捲、底部按鈕捲得到）。
     * 破譯頁期望高＝非歷史內容實測＋歷史期望高（小92/大150，鍵盤開44）；
     * 珍寶頁期望高＝內容實測與小300/大380取小。
     */
    private void applyPanelSize() {
        if (panelLayout == null || solverScroll == null || luckScroll == null) return;
        int width = dp(smallMode ? 238 : 302);
        panelLayout.setLayoutParams(new LinearLayout.LayoutParams(
                width, LinearLayout.LayoutParams.WRAP_CONTENT));
        boolean keypadOpen = keypadLayout != null
                && keypadLayout.getVisibility() == View.VISIBLE;
        int innerW = width - dp(20); // 面板左右 padding 各 dp(10)
        int fixed = dp(16) // 面板上下 padding 各 dp(8)
                + measureHeightPx(titleRow, innerW)
                + measureHeightPx(tabRow, innerW)
                + (keypadOpen ? measureHeightPx(keypadLayout, innerW) : 0);
        int available = screenHeightPx() - dp(8) - fixed;

        int historyDesired = keypadOpen ? dp(44) : dp(smallMode ? 92 : 150);
        int solverContent = measureHeightPx(solverPage, innerW);
        int historyActual = measureHeightPx(historyContainer, innerW);
        int solverDesired = solverContent - historyActual
                + Math.min(historyActual, historyDesired);
        int solverH = Math.min(solverDesired, Math.max(0, available));
        solverScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, solverH));

        int luckDesired = Math.min(measureHeightPx(luckPage, innerW),
                dp(smallMode ? 300 : 380));
        int luckH = Math.min(luckDesired, Math.max(0, available));
        luckScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, luckH));

        if (sizeBtn != null) sizeBtn.setText(smallMode ? "放大" : "縮小");
        clampToScreen();
        // layout 完成後再夾一次，避免 getHeight 還是舊尺寸（轉向時尤其）
        if (rootView != null) rootView.post(this::clampToScreen);
    }

    private LinearLayout buildSettingsLayout() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundedBg(0xFF26263A, 10));
        box.setPadding(dp(6), dp(4), dp(6), dp(4));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.setMargins(0, dp(2), 0, dp(2));
        box.setLayoutParams(boxLp);

        LinearLayout digitRow = new LinearLayout(this);
        digitRow.setOrientation(LinearLayout.HORIZONTAL);
        digitRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView digitLabel = label("位數", 12, 0xFFCCCCDD);
        digitRow.addView(digitLabel, new LinearLayout.LayoutParams(
                dp(34), LinearLayout.LayoutParams.WRAP_CONTENT));
        for (int i = 0; i < digitBtns.length; i++) {
            final int d = i + 3;
            digitBtns[i] = smallButton(d + "位");
            digitBtns[i].setTextSize(11);
            digitBtns[i].setPadding(dp(2), 0, dp(2), 0);
            digitBtns[i].setOnClickListener(v -> {
                AppState st = AppState.get();
                applyOverlaySettings(d, st.allowRepeat, st.allowLeadingZero);
            });
            digitRow.addView(digitBtns[i],
                    spacedLp(32, 1f));
        }
        box.addView(digitRow);

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        repeatBtn = smallButton("");
        repeatBtn.setOnClickListener(v -> {
            AppState st = AppState.get();
            applyOverlaySettings(st.digits, !st.allowRepeat, st.allowLeadingZero);
        });
        toggleRow.addView(repeatBtn, spacedLp(32, 1f));
        leadingZeroBtn = smallButton("");
        leadingZeroBtn.setOnClickListener(v -> {
            AppState st = AppState.get();
            applyOverlaySettings(st.digits, st.allowRepeat, !st.allowLeadingZero);
        });
        toggleRow.addView(leadingZeroBtn,
                spacedLp(32, 1f));
        box.addView(toggleRow);

        settingsNotice = label("", 12, 0xFFFFD479);
        settingsNotice.setVisibility(View.GONE);
        box.addView(settingsNotice);
        return box;
    }

    /** 面板改設定：即時生效、同步主畫面；規則改變清空舊紀錄並提示。 */
    private void applyOverlaySettings(int digits, boolean repeat, boolean leadingZero) {
        AppState st = AppState.get();
        if (digits == st.digits && repeat == st.allowRepeat
                && leadingZero == st.allowLeadingZero) {
            return;
        }
        int cleared = st.setSettings(digits, repeat, leadingZero);
        // 舊規則的待確認 OCR 與手動輸入一併作廢，避免套用到新規則
        clearPending();
        guessText = "";
        aText = "";
        bText = "";
        activeField = 0;
        refreshFields();
        settingsNotice.setText(cleared > 0
                ? "設定已更新，已清空 " + cleared + " 筆舊紀錄"
                : "設定已更新");
        settingsNotice.setVisibility(View.VISIBLE);
        refreshSettingsUi();
        refresh();
        clampToScreen();
    }

    private void refreshSettingsUi() {
        if (settingsLayout == null) return;
        AppState st = AppState.get();
        for (int i = 0; i < digitBtns.length; i++) {
            boolean selected = st.digits == i + 3;
            digitBtns[i].setText((i + 3) + "位" + (selected ? " ✓" : ""));
            digitBtns[i].setTextColor(selected ? 0xFF5B4BC4 : Color.BLACK);
        }
        repeatBtn.setText("重複：" + (st.allowRepeat ? "可 ✓" : "不可"));
        repeatBtn.setTextColor(st.allowRepeat ? 0xFF5B4BC4 : Color.BLACK);
        leadingZeroBtn.setText("首位0：" + (st.allowLeadingZero ? "可 ✓" : "不可"));
        leadingZeroBtn.setTextColor(st.allowLeadingZero ? 0xFF5B4BC4 : Color.BLACK);
    }

    private void setPanelVisible(boolean visible) {
        panelLayout.setVisibility(visible ? View.VISIBLE : View.GONE);
        bubbleLayout.setVisibility(visible ? View.GONE : View.VISIBLE);
        if (!visible) keypadLayout.setVisibility(View.GONE);
        applyPanelSize();
        if (visible) refresh();
        clampToScreen();
    }

    /** 拖曳移動懸浮窗；移動小於門檻視為輕點（onTap 可為 null）。 */
    private class DragListener implements View.OnTouchListener {
        private final Runnable onTap;
        private int startX, startY;
        private float touchX, touchY;
        private boolean moved;

        DragListener(Runnable onTap) {
            this.onTap = onTap;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = params.x;
                    startY = params.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) (e.getRawX() - touchX);
                    int dy = (int) (e.getRawY() - touchY);
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                    if (moved) {
                        // 確定是拖曳才顯示底部刪除目標；拖曳中放寬底部夾限，
                        // 面板很高時標題列才拖得到底部中央（放開未刪除會夾回螢幕內）
                        dragRelaxedBottom = true;
                        showDeleteTarget();
                        params.x = startX + dx;
                        params.y = startY + dy;
                        clampToScreen();
                        updateDeleteArmed(e.getRawX(), e.getRawY());
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean shouldDelete = moved && deleteArmed
                            && e.getAction() == MotionEvent.ACTION_UP;
                    hideDeleteTarget();
                    dragRelaxedBottom = false;
                    if (shouldDelete) {
                        // 拖進吸附半徑放開才結束懸浮窗進程（onDestroy 會移除所有 view）
                        stopSelf();
                        return true;
                    }
                    if (!moved && onTap != null
                            && e.getAction() == MotionEvent.ACTION_UP) {
                        onTap.run();
                    }
                    if (moved) {
                        clampToScreen();
                        savePosition();
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    private int[] screenSizePx() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect bounds = wm.getCurrentWindowMetrics().getBounds();
            return new int[]{bounds.width(), bounds.height()};
        }
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels};
    }

    /** 拖曳開始時在畫面底部中央顯示刪除目標（不可觸摸、不搶焦點）。 */
    private void showDeleteTarget() {
        if (deleteTargetShown || wm == null) return;
        try {
            if (deleteTargetView == null) {
                deleteTargetView = new LinearLayout(this);
                deleteTargetView.setOrientation(LinearLayout.VERTICAL);
                deleteTargetView.setGravity(Gravity.CENTER_HORIZONTAL);
                deleteTargetView.setFocusable(false);
                deleteTargetIcon = label("✕", 26, Color.WHITE);
                deleteTargetIcon.setGravity(Gravity.CENTER);
                deleteTargetIcon.setBackground(roundedBg(0xCC3A3A4A, DELETE_ICON_DP / 2));
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                        dp(DELETE_ICON_DP), dp(DELETE_ICON_DP));
                deleteTargetView.addView(deleteTargetIcon, iconLp);
                TextView hint = label("放開刪除", 12, Color.WHITE);
                hint.setGravity(Gravity.CENTER);
                hint.setShadowLayer(dp(2), 0, dp(1), 0xCC000000);
                LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                        dp(96), dp(DELETE_LABEL_DP));
                hintLp.topMargin = dp(4);
                deleteTargetView.addView(hint, hintLp);
            }
            WindowManager.LayoutParams tp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            tp.y = dp(DELETE_BOTTOM_MARGIN_DP);
            wm.addView(deleteTargetView, tp);
            deleteTargetShown = true;
            // 圓形圖示中心座標（觸摸點距離判斷用），依目前螢幕尺寸算，轉向後下次拖曳重算
            int[] size = screenSizePx();
            deleteCenterX = size[0] / 2;
            deleteCenterY = size[1] - dp(DELETE_BOTTOM_MARGIN_DP
                    + DELETE_LABEL_DP + 4 + DELETE_ICON_DP / 2);
            deleteArmed = false;
            refreshDeleteTargetStyle();
        } catch (Throwable ignored) {
            deleteTargetShown = false;
        }
    }

    private void hideDeleteTarget() {
        deleteArmed = false;
        if (!deleteTargetShown) return;
        deleteTargetShown = false;
        try {
            if (deleteTargetView != null && wm != null) wm.removeView(deleteTargetView);
        } catch (Throwable ignored) {
        }
    }

    private void updateDeleteArmed(float rawX, float rawY) {
        if (!deleteTargetShown || deleteCenterX < 0) return;
        double dist = Math.hypot(rawX - deleteCenterX, rawY - deleteCenterY);
        boolean armed = dist <= dp(DELETE_SNAP_RADIUS_DP);
        if (armed != deleteArmed) {
            deleteArmed = armed;
            refreshDeleteTargetStyle();
        }
    }

    private void refreshDeleteTargetStyle() {
        if (deleteTargetIcon == null) return;
        deleteTargetIcon.setBackground(roundedBg(
                deleteArmed ? 0xFFE5484D : 0xCC3A3A4A, DELETE_ICON_DP / 2));
        float scale = deleteArmed ? 1.18f : 1f;
        deleteTargetIcon.setScaleX(scale);
        deleteTargetIcon.setScaleY(scale);
    }

    private void savePosition() {
        getSharedPreferences("sana_solver", MODE_PRIVATE).edit()
                .putInt("overlay_x", params.x)
                .putInt("overlay_y", params.y)
                .apply();
    }

    /** 位置夾在螢幕內（橫向遊戲也適用）。 */
    private void clampToScreen() {
        if (rootView == null || params == null) return;
        int screenW, screenH;
        if (Build.VERSION.SDK_INT >= 30) {
            Rect bounds = wm.getCurrentWindowMetrics().getBounds();
            screenW = bounds.width();
            screenH = bounds.height();
        } else {
            DisplayMetrics m = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(m);
            screenW = m.widthPixels;
            screenH = m.heightPixels;
        }
        // 用量測尺寸而非 getWidth/getHeight：剛改完捲動區高度或剛轉向時
        // layout 還沒跑，舊尺寸會讓面板夾錯位置、底部留在螢幕外
        rootView.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int viewW = rootView.getMeasuredWidth() > 0
                ? rootView.getMeasuredWidth() : dp(302);
        int viewH = rootView.getMeasuredHeight() > 0
                ? rootView.getMeasuredHeight() : dp(400);
        params.x = Math.max(0, Math.min(params.x, Math.max(0, screenW - viewW)));
        // 拖曳中放寬底部：面板很高時標題列也要拖得到底部中央刪除目標，
        // 放開未刪除時 DragListener 會再 clamp 一次夾回螢幕內
        int maxY = dragRelaxedBottom
                ? Math.max(0, screenH - dp(40))
                : Math.max(0, screenH - viewH);
        params.y = Math.max(0, Math.min(params.y, maxY));
        try {
            wm.updateViewLayout(rootView, params);
        } catch (Throwable ignored) {
        }
    }

    private void manualAdd() {
        AppState st = AppState.get();
        if (guessText.length() != st.digits || aText.isEmpty() || bText.isEmpty()) {
            toast("請輸入 " + st.digits + " 位猜測與 A/B");
            return;
        }
        int a = Integer.parseInt(aText);
        int b = Integer.parseInt(bText);
        if (a + b > st.digits) {
            toast("A+B 不能超過位數");
            return;
        }
        if (st.addRecord(new Solver.Record(guessText, a, b))) {
            guessText = "";
            aText = "";
            bText = "";
            activeField = 0;
            refreshFields();
        } else {
            toast("紀錄重複或位數不符");
        }
    }

    /** 清空 OCR 待確認累積與確認區顯示。 */
    private void clearPending() {
        pendingRecords.clear();
        pendingConflicts.clear();
        lastOcrDebug = null;
        lastOcrRaw = null;
        lastSkippedExisting = 0;
        lastNewAdded = 0;
        lastUnionCount = 0;
        if (ocrContainer != null) ocrContainer.removeAllViews();
    }

    private void refreshCaptureWarning() {
        int vis = CaptureService.hasCaptureMethod()
                ? View.GONE : View.VISIBLE;
        boolean changed = false;
        if (captureWarningLayout != null
                && captureWarningLayout.getVisibility() != vis) {
            captureWarningLayout.setVisibility(vis);
            changed = true;
        }
        if (luckCaptureWarningLayout != null
                && luckCaptureWarningLayout.getVisibility() != vis) {
            luckCaptureWarningLayout.setVisibility(vis);
            changed = true;
        }
        if (changed) applyPanelSize();
    }

    private void openMainForCapture() {
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.putExtra(MainActivity.EXTRA_OPEN_CAPTURE, true);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            setPanelVisible(false);
        } catch (Throwable t) {
            toastLong("無法開啟主程式，請手動切回紗奈解題助手重新授權，建議選整個螢幕");
        }
    }

    @Override
    public void onCaptureStateChanged(boolean authorized) {
        refreshCaptureWarning();
        applyPanelSize();
    }

    private void runOcr() {
        if (!CaptureService.hasCaptureMethod()) {
            refreshCaptureWarning();
            toastLong("螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕");
            return;
        }
        // 先完全隱藏懸浮窗（泡泡+面板），等新幀再截，避免擋住紀錄或截到自己
        hideDeleteTarget();
        rootView.setVisibility(View.GONE);
        new Handler(Looper.getMainLooper()).postDelayed(() ->
                CaptureService.capture(bitmap -> {
                    rootView.setVisibility(View.VISIBLE);
                    clampToScreen();
                    if (bitmap == null) {
                        refreshCaptureWarning();
                        toastLong("螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕");
                        return;
                    }
                    try {
                        if (recognizer == null) {
                            recognizer = TextRecognition.getClient(
                                    TextRecognizerOptions.DEFAULT_OPTIONS);
                        }
                    } catch (Throwable t) {
                        toastLong("OCR 初始化失敗：" + t.getClass().getName() + ": " + t.getMessage());
                        return;
                    }
                    runOcrPasses(bitmap);
                }), 150);
    }

    // ---- OCR 多路前處理（1.0.4）----
    // 第五人格紀錄在左側小字、深底白/綠/黃字，整圖 OCR 容易漏。
    // 依序跑：原圖 / 左側裁切放大 / 裁切灰階對比 / 裁切二值化反相，
    // 四路全部聯集合併去重（1.0.6，防漏看）；除錯資訊一併顯示。

    private static final class OcrPass {
        final String name;
        final Bitmap bitmap;
        final boolean crop;
        List<Solver.Record> found = new ArrayList<>();
        String rawText = "";
        String error = null;
        OcrPass(String name, Bitmap bitmap, boolean crop) {
            this.name = name; this.bitmap = bitmap; this.crop = crop;
        }
    }

    private void runOcrPasses(Bitmap bitmap) {
        List<OcrPass> passes = new ArrayList<>();
        try {
            passes.add(new OcrPass("原圖", bitmap, false));
            Bitmap crop = cropLeftScaled(bitmap);
            if (crop != null) {
                passes.add(new OcrPass("左裁放大", crop, true));
                passes.add(new OcrPass("左裁對比", contrastGray(crop), true));
                passes.add(new OcrPass("左裁二值", binarizeInvert(crop), true));
            }
        } catch (Throwable t) {
            toastLong("OCR 前處理失敗：" + t.getClass().getName() + ": " + t.getMessage());
            return;
        }
        runPass(passes, 0, bitmap);
    }

    private void runPass(List<OcrPass> passes, int index, Bitmap original) {
        if (index >= passes.size()) {
            finishOcrPasses(passes, original);
            return;
        }
        OcrPass pass = passes.get(index);
        recognizer.process(InputImage.fromBitmap(pass.bitmap, 0))
                .addOnSuccessListener(result -> {
                    pass.rawText = result.getText() == null ? "" : result.getText();
                    pass.found = parseOcrResult(result);
                    runPass(passes, index + 1, original);
                })
                .addOnFailureListener(e -> {
                    pass.error = e.getClass().getSimpleName() + ": " + e.getMessage();
                    runPass(passes, index + 1, original);
                });
    }

    private void finishOcrPasses(List<OcrPass> passes, Bitmap original) {
        // 1.0.6：四路全部聯集合併去重（不再只取裁切路或原圖），
        // 同猜測不同 A/B 以出現在幾路投票取多數，平手保留全部標記衝突
        List<List<Solver.Record>> passResults = new ArrayList<>();
        StringBuilder debug = new StringBuilder();
        debug.append("截圖 ").append(original.getWidth()).append("x")
                .append(original.getHeight());
        for (OcrPass p : passes) {
            debug.append("\n").append(p.name).append("：解析 ")
                    .append(p.found.size()).append(" 筆");
            if (p.error != null) debug.append("（失敗 ").append(p.error).append("）");
            passResults.add(p.found);
        }
        OcrParser.Merged merged = OcrParser.mergePasses(passResults);
        debug.append("\n四路聯集：").append(merged.records.size()).append(" 筆");
        lastUnionCount = merged.records.size();
        pendingConflicts.addAll(merged.conflictGuesses);

        // 只累積「新紀錄」：已套用的略過並計數；與已套用同猜測不同 A/B
        // 視為衝突略過（多半 OCR 誤讀），不進待確認
        AppState st = AppState.get();
        int skipped = 0;
        int added = 0;
        for (Solver.Record r : merged.records) {
            boolean exists = false;
            for (Solver.Record e : st.history) {
                if (e.guess.equals(r.guess)) {
                    exists = true;
                    if (e.a != r.a || e.b != r.b) pendingConflicts.add(r.guess);
                    break;
                }
            }
            if (exists) { skipped++; continue; }
            boolean dupPending = false;
            for (Solver.Record e : pendingRecords) {
                if (e.guess.equals(r.guess) && e.a == r.a && e.b == r.b) {
                    dupPending = true;
                    break;
                }
            }
            if (!dupPending) {
                // 與既有待確認同猜測不同 A/B：保留兩筆標記衝突，讓使用者刪錯的
                for (Solver.Record e : pendingRecords) {
                    if (e.guess.equals(r.guess)) pendingConflicts.add(r.guess);
                }
                pendingRecords.add(r);
                added++;
            }
        }
        lastSkippedExisting = skipped;
        lastNewAdded = added;
        debug.append("，新 ").append(added).append(" 筆、已存在略過 ")
                .append(skipped).append(" 筆");

        StringBuilder raw = new StringBuilder();
        for (OcrPass p : passes) {
            if (p.rawText.trim().isEmpty()) continue;
            if (raw.length() > 0) raw.append("\n---\n");
            raw.append("[").append(p.name).append("]\n").append(p.rawText.trim());
        }
        if (raw.length() == 0) raw.append("（ML Kit 沒讀到任何文字）");
        lastOcrDebug = debug.toString();
        lastOcrRaw = raw.toString();
        renderPending();
        refresh(); // 待確認未套用時建議區改提示先套用，避免重複建議已猜過的
    }

    /** 裁左側 30%（橫向）/ 45%（直向）並放大到寬約 1500px。 */
    private Bitmap cropLeftScaled(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        double ratio = w >= h ? 0.30 : 0.45;
        int cropW = Math.max(1, (int) (w * ratio));
        Bitmap crop = Bitmap.createBitmap(src, 0, 0, cropW, h);
        int targetW = 1500;
        if (cropW >= targetW) return crop;
        float scale = (float) targetW / cropW;
        Bitmap scaled = Bitmap.createScaledBitmap(
                crop, targetW, Math.max(1, (int) (h * scale)), true);
        if (scaled != crop) crop.recycle();
        return scaled;
    }

    /** 灰階＋對比拉伸（深底亮字拉開差距）。 */
    private Bitmap contrastGray(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(
                src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint();
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0f);
        float contrast = 1.8f, translate = -90f;
        ColorMatrix stretch = new ColorMatrix(new float[]{
                contrast, 0, 0, 0, translate,
                0, contrast, 0, 0, translate,
                0, 0, contrast, 0, translate,
                0, 0, 0, 1, 0});
        cm.postConcat(stretch);
        paint.setColorFilter(new ColorMatrixColorFilter(cm));
        canvas.drawBitmap(src, 0, 0, paint);
        return out;
    }

    /** 二值化並反相：深底亮字 → 白底黑字（ML Kit 較習慣）。 */
    private Bitmap binarizeInvert(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[w * h];
        src.getPixels(pixels, 0, w, 0, 0, w, h);
        for (int i = 0; i < pixels.length; i++) {
            int c = pixels[i];
            int lum = (int) (0.299f * Color.red(c)
                    + 0.587f * Color.green(c) + 0.114f * Color.blue(c));
            pixels[i] = lum > 110 ? Color.BLACK : Color.WHITE;
        }
        out.setPixels(pixels, 0, w, 0, 0, w, h);
        return out;
    }

    /** 表格座標解析優先，再合併純文字解析。 */
    private List<Solver.Record> parseOcrResult(Text result) {
        int digits = AppState.get().digits;
        List<OcrParser.Token> tokens = new ArrayList<>();
        for (Text.TextBlock block : result.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                for (Text.Element element : line.getElements()) {
                    Rect box = element.getBoundingBox();
                    if (box == null) box = line.getBoundingBox();
                    if (box == null) continue;
                    tokens.add(new OcrParser.Token(
                            element.getText(), box.left, box.top, box.right, box.bottom));
                }
            }
        }
        List<Solver.Record> table = OcrParser.parseTokens(tokens, digits);
        List<Solver.Record> text = OcrParser.parse(result.getText(), digits);
        return OcrParser.merge(table, text);
    }

    /**
     * OCR 待確認區（1.0.6）：多次識別累積合併，只顯示新紀錄，
     * 逐筆可刪；套用後建議立刻更新，取消清空待確認。
     */
    private void renderPending() {
        ocrContainer.removeAllViews();
        if (lastOcrDebug == null) return;
        boolean few = lastUnionCount <= 3;
        if (pendingRecords.isEmpty()) {
            if (lastUnionCount == 0) {
                ocrContainer.addView(label(
                        "沒識別到紀錄，可能漏看，可捲動畫面再識別一次累積",
                        12, 0xFFFF9E9E));
            } else {
                ocrContainer.addView(label(
                        "識別到的都是已套用紀錄（略過 " + lastSkippedExisting
                                + " 筆），沒有新紀錄",
                        12, 0xFFB8F0C8));
                if (few) {
                    ocrContainer.addView(label(
                            "解析筆數少，可能漏看，可捲動畫面再識別一次累積",
                            12, 0xFFFFD479));
                }
            }
            addDebugViews(lastOcrDebug, lastOcrRaw, lastUnionCount == 0);
            applyPanelSize();
            return;
        }
        ocrContainer.addView(label(
                "待確認 " + pendingRecords.size() + " 筆新紀錄（累積中），確認後套用：",
                12, Color.WHITE));
        StringBuilder sub = new StringBuilder();
        sub.append("本次新增 ").append(lastNewAdded).append(" 筆");
        if (lastSkippedExisting > 0) {
            sub.append("，已存在略過 ").append(lastSkippedExisting).append(" 筆");
        }
        ocrContainer.addView(label(sub.toString(), 11, 0xFF9A9AB0));
        if (few) {
            ocrContainer.addView(label(
                    "解析筆數少，可能漏看，可捲動畫面再識別一次累積",
                    12, 0xFFFFD479));
        }
        for (Solver.Record r : new ArrayList<>(pendingRecords)) {
            boolean conflict = pendingConflicts.contains(r.guess);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = label("・" + r.toString()
                            + (conflict ? " ⚠衝突" : ""),
                    13, conflict ? 0xFFFFD479 : 0xFFB8F0C8);
            row.addView(t, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button del = smallButton("✕");
            del.setOnClickListener(v -> {
                pendingRecords.remove(r);
                // 同猜測只剩一筆就解除衝突標記
                int same = 0;
                for (Solver.Record e : pendingRecords) {
                    if (e.guess.equals(r.guess)) same++;
                }
                if (same <= 1) pendingConflicts.remove(r.guess);
                renderPending();
                refresh();
            });
            row.addView(del);
            ocrContainer.addView(row);
        }
        if (!pendingConflicts.isEmpty()) {
            ocrContainer.addView(label(
                    "⚠ 同猜測回饋衝突，請刪掉讀錯的那筆再套用",
                    11, 0xFFFFD479));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button applyBtn = smallButton("套用");
        applyBtn.setOnClickListener(v -> {
            List<Solver.Record> toApply = new ArrayList<>(pendingRecords);
            clearPending();
            int added = AppState.get().addRecords(toApply);
            toast(added > 0 ? "已套用 " + added + " 筆" : "都是已存在的紀錄");
            refresh();
            clampToScreen();
        });
        row.addView(applyBtn);
        Button cancelBtn = smallButton("取消清空");
        cancelBtn.setOnClickListener(v -> {
            clearPending();
            refresh();
            clampToScreen();
        });
        row.addView(cancelBtn);
        ocrContainer.addView(row);
        addDebugViews(lastOcrDebug, lastOcrRaw, false);
        applyPanelSize();
    }

    /** 除錯區：截圖尺寸/各路筆數 + 可展開捲動的 OCR 原始文字。 */
    private void addDebugViews(String debug, String rawText, boolean expandRaw) {
        TextView dbg = label(debug, 11, 0xFF9A9AB0);
        ocrContainer.addView(dbg);
        Button toggle = smallButton(expandRaw ? "收起原始文字" : "看 OCR 原始文字");
        ScrollView scroll = new ScrollView(this);
        TextView raw = label(rawText.length() > 2000
                ? rawText.substring(0, 2000) + "…" : rawText, 11, 0xFFCCCCDD);
        raw.setTextIsSelectable(false);
        scroll.addView(raw);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(150)));
        scroll.setVisibility(expandRaw ? View.VISIBLE : View.GONE);
        toggle.setOnClickListener(v -> {
            boolean show = scroll.getVisibility() != View.VISIBLE;
            scroll.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "收起原始文字" : "看 OCR 原始文字");
            clampToScreen();
        });
        ocrContainer.addView(toggle);
        ocrContainer.addView(scroll);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void toastLong(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void refresh() {
        AppState st = AppState.get();
        refreshCaptureWarning();
        refreshSettingsUi();
        // 待確認未套用時不顯示建議（建議可能正是待確認裡已猜過的，如 498579），
        // 先套用再看更新後的建議；已套用紀錄的建議排除由 Solver 保證
        String summary;
        if (!pendingRecords.isEmpty()) {
            summary = "有 " + pendingRecords.size()
                    + " 筆待確認未套用，先套用再看建議";
            if (st.result != null) {
                summary += "\n（已套用紀錄候選 " + st.result.candidateCount + " 個）";
            }
        } else {
            summary = st.resultSummary();
        }
        panelResult.setText(summary
                + "\n（" + st.digits + " 位・" + (st.allowRepeat ? "可重複" : "不重複")
                + "・首位0" + (st.allowLeadingZero ? "可" : "不可") + "）");
        historyContainer.removeAllViews();
        if (st.history.isEmpty()) {
            historyContainer.addView(label("尚無紀錄，截圖識別或手動新增", 12, 0xFF9A9AB0));
        }
        for (int i = 0; i < st.history.size(); i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = label((i + 1) + ". " + st.history.get(i).toString(), 13, Color.WHITE);
            row.addView(t, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button del = smallButton("✕");
            del.setOnClickListener(v -> AppState.get().removeRecord(index));
            row.addView(del);
            historyContainer.addView(row);
        }
        if (st.result != null && !st.result.candidates.isEmpty()
                && st.result.candidateCount > 1) {
            StringBuilder sb = new StringBuilder("候選：");
            for (String c : st.result.candidates) sb.append(c).append(' ');
            TextView t = label(sb.toString().trim(), 12, 0xFFB8F0C8);
            historyContainer.addView(t);
        }
        refreshLuckOverlay();
    }

    @Override
    public void onStateChanged() {
        if (panelLayout != null && panelLayout.getVisibility() == View.VISIBLE) refresh();
    }

    @Override
    public void onLuckChanged() {
        refreshLuckOverlay();
        clampToScreen();
    }

    // ---- 珍寶試算分頁（懸浮窗）----

    private LinearLayout buildLuckPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(2), dp(2), dp(2), dp(12));

        String[] shortNames = {"一般賽季", "記憶珍寶", "深淵珍寶", "聯動精華", "傑克精華"};
        LinearLayout poolRow1 = new LinearLayout(this);
        poolRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout poolRow2 = new LinearLayout(this);
        poolRow2.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < shortNames.length; i++) {
            final String poolId = LuckCalculator.POOL_IDS[i];
            luckPoolBtns[i] = smallButton(shortNames[i]);
            luckPoolBtns[i].setTextSize(11);
            luckPoolBtns[i].setPadding(dp(4), 0, dp(4), 0);
            luckPoolBtns[i].setOnClickListener(v -> LuckState.get().setPool(poolId));
            LinearLayout row = i < 3 ? poolRow1 : poolRow2;
            row.addView(luckPoolBtns[i],
                    spacedLp(34, 1));
        }
        page.addView(poolRow1);
        page.addView(poolRow2);

        page.addView(luckFieldRow(
                new int[]{LuckState.F_N, LuckState.F_S, LuckState.F_A},
                new String[]{"抽數", "稀世", "奇珍"}));
        page.addView(luckFieldRow(
                new int[]{LuckState.F_TS, LuckState.F_US},
                new String[]{"稀世總件數", "稀世不重複"}));
        page.addView(luckFieldRow(
                new int[]{LuckState.F_TA, LuckState.F_UA},
                new String[]{"奇珍總件數", "奇珍不重複"}));

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        luckNrBtn = smallButton("保證不重複");
        luckNrBtn.setTextSize(11);
        luckNrBtn.setPadding(dp(4), 0, dp(4), 0);
        luckNrBtn.setOnClickListener(v -> {
            LuckState st = LuckState.get();
            if (LuckCalculator.isFixedGuaranteed(st.pool)) {
                toast("深淵／記憶珍寶固定保證不重複");
            } else {
                st.setNr(!st.nr);
            }
        });
        toggleRow.addView(luckNrBtn, spacedLp(34, 1.2f));
        luckCsBtn = smallButton("稀世集齊");
        luckCsBtn.setTextSize(11);
        luckCsBtn.setPadding(dp(2), 0, dp(2), 0);
        luckCsBtn.setOnClickListener(v -> {
            LuckState st = LuckState.get();
            st.setCs(!st.cs);
        });
        toggleRow.addView(luckCsBtn, spacedLp(34, 1));
        luckCaBtn = smallButton("奇珍集齊");
        luckCaBtn.setTextSize(11);
        luckCaBtn.setPadding(dp(2), 0, dp(2), 0);
        luckCaBtn.setOnClickListener(v -> {
            LuckState st = LuckState.get();
            st.setCa(!st.ca);
        });
        toggleRow.addView(luckCaBtn, spacedLp(34, 1));
        page.addView(toggleRow);

        luckResultText = label("", 15, 0xFFFFD479);
        luckResultText.setPadding(0, dp(4), 0, dp(4));
        page.addView(luckResultText);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button ocrBtn = smallButton("📷 截圖識別");
        ocrBtn.setOnClickListener(v -> runLuckOcr());
        actionRow.addView(ocrBtn, spacedLp(36, 1.4f));
        Button saveBtn = smallButton("保存");
        saveBtn.setOnClickListener(v -> toast(LuckState.get().saveRecord()
                ? "已保存到本機歷史" : "請先輸入合法數字算出分數"));
        actionRow.addView(saveBtn, spacedLp(36, 0.8f));
        Button clearFieldBtn = smallButton("清欄");
        clearFieldBtn.setOnClickListener(v ->
                LuckState.get().setField(luckActiveField, ""));
        actionRow.addView(clearFieldBtn, spacedLp(36, 0.8f));
        Button clearBtn = smallButton("清空");
        clearBtn.setOnClickListener(v -> LuckState.get().clearInputs());
        actionRow.addView(clearBtn, spacedLp(36, 0.8f));
        page.addView(actionRow);

        luckOcrContainer = new LinearLayout(this);
        luckOcrContainer.setOrientation(LinearLayout.VERTICAL);
        page.addView(luckOcrContainer);

        page.addView(label("點欄位用鍵盤輸入，⌫ 刪到空＝留空。"
                + "不重複留空只算稀有度；保證不重複型自動推導不用填。",
                11, 0xFF9A9AB0));
        return page;
    }

    private LinearLayout luckFieldRow(int[] indexes, String[] labels) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < indexes.length; i++) {
            final int index = indexes[i];
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView lab = label(labels[i], 11, 0xFFCCCCDD);
            lab.setGravity(Gravity.CENTER);
            col.addView(lab);
            TextView field = label("", 15, Color.WHITE);
            field.setGravity(Gravity.CENTER);
            field.setBackground(roundedBg(0xFF2E2E44, 8));
            field.setOnClickListener(v -> {
                LuckState st = LuckState.get();
                LuckCalculator.Result r = st.result();
                if ((index == LuckState.F_TS || index == LuckState.F_TA)
                        && "memory".equals(st.pool)) {
                    toast("舊賽季總件數鎖定稀世 45／奇珍 210");
                    return;
                }
                if (index == LuckState.F_US && (r.guaranteed || st.cs)) {
                    toast("稀世不重複自動推導，不用填");
                    return;
                }
                if (index == LuckState.F_UA && (r.guaranteed || st.ca)) {
                    toast("奇珍不重複自動推導，不用填");
                    return;
                }
                luckActiveField = index;
                keypadLayout.setVisibility(View.VISIBLE);
                applyPanelSize();
                refreshLuckOverlay();
                clampToScreen();
            });
            luckFields[index] = field;
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
            flp.setMargins(dp(3), dp(1), dp(3), dp(2));
            col.addView(field, flp);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        return row;
    }

    private void onLuckKeypadKey(String key) {
        if ("收起".equals(key)) {
            keypadLayout.setVisibility(View.GONE);
            applyPanelSize();
            refreshLuckOverlay();
            return;
        }
        LuckState st = LuckState.get();
        String current = st.field(luckActiveField);
        if ("⌫".equals(key)) {
            if (!current.isEmpty()) {
                st.setField(luckActiveField,
                        current.substring(0, current.length() - 1));
            }
            return;
        }
        int limit = luckActiveField <= LuckState.F_A ? 7 : 4;
        if (current.length() >= limit) return;
        // 前導 0 直接取代，避免 0 後面接數字變成 059
        st.setField(luckActiveField, "0".equals(current) ? key : current + key);
    }

    private void styleToggle(Button btn, boolean selected) {
        btn.setBackground(roundedBg(selected ? 0xFF5B4BC4 : 0xFF3A3A55, 8));
        btn.setTextColor(selected ? Color.WHITE : 0xFFCCCCDD);
    }

    private void refreshLuckOverlay() {
        if (tabSolverBtn == null || luckScroll == null) return;
        LuckState st = LuckState.get();
        boolean luck = st.tab == LuckState.TAB_LUCK;
        solverScroll.setVisibility(luck ? View.GONE : View.VISIBLE);
        luckScroll.setVisibility(luck ? View.VISIBLE : View.GONE);
        styleToggle(tabSolverBtn, !luck);
        styleToggle(tabLuckBtn, luck);
        if (!luck) {
            applyPanelSize();
            return;
        }

        LuckCalculator.Result r = st.result();
        for (int i = 0; i < luckPoolBtns.length; i++) {
            styleToggle(luckPoolBtns[i],
                    LuckCalculator.POOL_IDS[i].equals(st.pool));
        }
        String[] hints = {"抽數", "稀世", "奇珍", "總件數", "留空", "總件數", "留空"};
        boolean keypadOpen = keypadLayout != null
                && keypadLayout.getVisibility() == View.VISIBLE;
        for (int i = 0; i < LuckState.FIELD_COUNT; i++) {
            String display = st.field(i);
            boolean derived = false;
            if (i == LuckState.F_US && r.derivedUs != null && (r.guaranteed || st.cs)) {
                display = String.valueOf(r.derivedUs);
                derived = true;
            }
            if (i == LuckState.F_UA && r.derivedUa != null && (r.guaranteed || st.ca)) {
                display = String.valueOf(r.derivedUa);
                derived = true;
            }
            boolean active = keypadOpen && luckActiveField == i;
            luckFields[i].setText(display.isEmpty() ? hints[i] : display);
            luckFields[i].setTextColor(display.isEmpty() ? 0xFF9A9AB0
                    : derived ? 0xFFB8F0C8 : Color.WHITE);
            luckFields[i].setBackground(roundedBg(active ? 0xFF4A3F7A : 0xFF2E2E44, 8));
        }
        boolean fixed = LuckCalculator.isFixedGuaranteed(st.pool);
        luckNrBtn.setText(fixed ? "固定保證"
                : "不重複：" + (st.nr ? "開✓" : "關"));
        styleToggle(luckNrBtn, fixed || st.nr);
        luckCsBtn.setText("稀世集齊" + (st.cs ? "✓" : ""));
        styleToggle(luckCsBtn, st.cs);
        luckCaBtn.setText("奇珍集齊" + (st.ca ? "✓" : ""));
        styleToggle(luckCaBtn, st.ca);

        if (r.invalid) {
            luckResultText.setText("⚠ " + r.error + "，尚未計分");
            luckResultText.setTextColor(0xFFFF9E9E);
        } else if (!r.hasScore) {
            luckResultText.setText("輸入抽數、稀世、奇珍後即時計算，"
                    + "或截圖識別彙總句");
            luckResultText.setTextColor(0xFFCCCCDD);
        } else {
            LuckCalculator.Input in = st.input();
            StringBuilder sb = new StringBuilder();
            sb.append(r.score).append(" 分・").append(r.label())
                    .append("（").append(in.n).append("抽 稀世").append(in.s)
                    .append(" 奇珍").append(in.a).append("）");
            if (r.rarityOnly()) {
                sb.append("\n只算稀有度 ").append(r.rarity)
                        .append("（填不重複後 40/30/30）");
            } else {
                sb.append("\n稀有度 ").append(r.rarity)
                        .append("／不重複 ").append(r.eff)
                        .append("／收集 ").append(r.coll);
            }
            luckResultText.setText(sb.toString());
            luckResultText.setTextColor(0xFFFFD479);
        }
        renderLuckPending();
        applyPanelSize();
    }

    /** 珍寶 OCR 待確認區：與破譯待確認完全分開，套用才填入。 */
    private void renderLuckPending() {
        if (luckOcrContainer == null) return;
        luckOcrContainer.removeAllViews();
        if (luckOcrMessage != null) {
            luckOcrContainer.addView(label(luckOcrMessage, 12, 0xFFFFD479));
            if (luckOcrRaw != null && !luckOcrRaw.trim().isEmpty()) {
                addLuckRawToggle(luckOcrRaw);
            }
            Button closeBtn = smallButton("關閉提示");
            closeBtn.setOnClickListener(v -> {
                luckOcrMessage = null;
                luckOcrRaw = null;
                renderLuckPending();
                clampToScreen();
            });
            luckOcrContainer.addView(closeBtn);
            return;
        }
        if (luckPending == null) return;
        LuckState st = LuckState.get();
        String poolText = luckPending.pool != null
                ? LuckCalculator.poolName(luckPending.pool)
                        + (luckPending.name.isEmpty() ? "" : "（" + luckPending.name + "）")
                : "判斷不出池別，保留目前池別「" + LuckCalculator.poolName(st.pool)
                        + "」，請確認";
        luckOcrContainer.addView(label("待確認：" + poolText, 12, Color.WHITE));
        luckOcrContainer.addView(label(
                "抽數 " + valueOrQ(luckPending.n)
                        + "／稀世 " + valueOrQ(luckPending.s)
                        + "／奇珍 " + valueOrQ(luckPending.a)
                        + "，套用後請確認不重複件數",
                12, 0xFFB8F0C8));
        StringBuilder missing = new StringBuilder();
        if (luckPending.n == null) missing.append("抽數");
        if (luckPending.s == null) {
            if (missing.length() > 0) missing.append("、");
            missing.append("稀世");
        }
        if (luckPending.a == null) {
            if (missing.length() > 0) missing.append("、");
            missing.append("奇珍");
        }
        if (missing.length() > 0) {
            luckOcrContainer.addView(label(
                    "⚠ " + missing + "沒讀到（?），套用只填有讀到的欄位，"
                            + "缺欄保留原輸入、請手動補上",
                    12, 0xFFFFD479));
        }
        if (luckPending.conflict) {
            luckOcrContainer.addView(label(
                    "⚠ 有幾路讀到不同數字（" + luckPending.conflictFields
                            + "），已取多數決，請確認",
                    12, 0xFFFFD479));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button applyBtn = smallButton("套用");
        applyBtn.setOnClickListener(v -> {
            LuckOcrParser.Result pending = luckPending;
            luckPending = null;
            luckOcrRaw = null;
            LuckState.get().applyOcr(pending.pool, pending.n, pending.s, pending.a);
            toast("已套用，請確認池別與不重複件數");
            refreshLuckOverlay();
            clampToScreen();
        });
        row.addView(applyBtn, spacedLp(36, 1));
        Button cancelBtn = smallButton("取消");
        cancelBtn.setOnClickListener(v -> {
            luckPending = null;
            luckOcrRaw = null;
            renderLuckPending();
            clampToScreen();
        });
        row.addView(cancelBtn, spacedLp(36, 1));
        luckOcrContainer.addView(row);
        if (luckOcrRaw != null && !luckOcrRaw.trim().isEmpty()) {
            addLuckRawToggle(luckOcrRaw);
        }
    }

    private String valueOrQ(Integer v) {
        return v == null ? "?" : String.valueOf(v);
    }

    private void addLuckRawToggle(String rawText) {
        Button toggle = smallButton("看 OCR 原始文字");
        ScrollView scroll = new ScrollView(this);
        TextView raw = label(rawText.length() > 2000
                ? rawText.substring(0, 2000) + "…" : rawText, 11, 0xFFCCCCDD);
        scroll.addView(raw);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(120)));
        scroll.setVisibility(View.GONE);
        toggle.setOnClickListener(v -> {
            boolean show = scroll.getVisibility() != View.VISIBLE;
            scroll.setVisibility(show ? View.VISIBLE : View.GONE);
            toggle.setText(show ? "收起原始文字" : "看 OCR 原始文字");
            clampToScreen();
        });
        luckOcrContainer.addView(toggle);
        luckOcrContainer.addView(scroll);
    }

    /** 珍寶截圖識別：中文 ML Kit 離線模型，隱藏懸浮窗截圖比照破譯流程。 */
    private void runLuckOcr() {
        if (!CaptureService.hasCaptureMethod()) {
            refreshCaptureWarning();
            toastLong("螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕");
            return;
        }
        hideDeleteTarget();
        rootView.setVisibility(View.GONE);
        new Handler(Looper.getMainLooper()).postDelayed(() ->
                CaptureService.capture(bitmap -> {
                    rootView.setVisibility(View.VISIBLE);
                    clampToScreen();
                    if (bitmap == null) {
                        refreshCaptureWarning();
                        toastLong("螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕");
                        return;
                    }
                    try {
                        if (chineseRecognizer == null) {
                            chineseRecognizer = TextRecognition.getClient(
                                    new ChineseTextRecognizerOptions.Builder().build());
                        }
                    } catch (Throwable t) {
                        toastLong("中文 OCR 初始化失敗：" + t.getClass().getName()
                                + ": " + t.getMessage());
                        return;
                    }
                    // 六路循序識別，順序即投票平手優先序：
                    // 左下彙總句裁切放大（彙總句在左下小字，全圖容易漏）＋對比/二值變體、
                    // 原圖、右上裁切（精華積分錨點）、原圖對比
                    List<Bitmap> passes = new ArrayList<>();
                    List<String> names = new ArrayList<>();
                    Bitmap summary = cropSummaryScaled(bitmap);
                    if (summary != null) {
                        passes.add(summary);
                        names.add("左下裁切");
                        try {
                            passes.add(contrastGray(summary));
                            names.add("左下對比");
                        } catch (Throwable ignored) {
                        }
                        try {
                            passes.add(binarizeInvert(summary));
                            names.add("左下二值");
                        } catch (Throwable ignored) {
                        }
                    }
                    passes.add(bitmap);
                    names.add("原圖");
                    Bitmap topRight = cropTopRightScaled(bitmap);
                    if (topRight != null) {
                        passes.add(topRight);
                        names.add("右上裁切");
                    }
                    try {
                        passes.add(contrastGray(bitmap));
                        names.add("原圖對比");
                    } catch (Throwable ignored) {
                    }
                    runLuckPass(passes, names, 0, new ArrayList<>(), bitmap);
                }), 150);
    }

    private void runLuckPass(List<Bitmap> passes, List<String> names,
                             int index, List<String> texts, Bitmap original) {
        if (index >= passes.size()) {
            // 各路分別 parse 後逐欄投票合併，不串起來只 parse 一次
            // （避免某路誤讀數字搶先被採用）；原始文字含每一路名稱供回報
            StringBuilder raw = new StringBuilder();
            List<LuckOcrParser.Result> results = new ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                if (raw.length() > 0) raw.append("\n---\n");
                raw.append('[').append(names.get(i)).append("]\n")
                        .append(texts.get(i).trim().isEmpty()
                                ? "（無文字）" : texts.get(i).trim());
                results.add(LuckOcrParser.parse(texts.get(i)));
            }
            luckOcrRaw = raw.toString();
            LuckOcrParser.Result parsed = LuckOcrParser.mergeResults(results);
            for (Bitmap b : passes) {
                if (b != original && !b.isRecycled()) b.recycle();
            }
            if (!parsed.hasAnyNumber()) {
                luckPending = null;
                // 讀到保底倒數句 = 池子主畫面左下還沒切到彙總顯示，指引點保底
                // 倒數旁小箭頭切換（「獲取紀錄」是看近十條，不是彙總畫面）；
                // 保底數字已在 parser 剔除，不會產生假待確認
                luckOcrMessage = parsed.pityCountdown
                        ? "這是池子主畫面，只有保底倒數、沒有彙總句。"
                                + "請點保底倒數旁邊的小箭頭，切換成「已開啟X件，"
                                + "共獲得Y件稀世…」的彙總顯示後再識別，或手動輸入。"
                        : "讀不到數字。請確認畫面左下有「已開啟X件，"
                                + "共獲得Y件稀世…」彙總句（保底倒數旁小箭頭可切換）"
                                + "再識別，或手動輸入。可展開下方 OCR 原始文字截圖回報。";
            } else {
                luckPending = parsed;
                luckOcrMessage = null;
            }
            renderLuckPending();
            clampToScreen();
            return;
        }
        chineseRecognizer.process(InputImage.fromBitmap(passes.get(index), 0))
                .addOnSuccessListener(result -> {
                    texts.add(result.getText() == null ? "" : result.getText());
                    runLuckPass(passes, names, index + 1, texts, original);
                })
                .addOnFailureListener(e -> {
                    texts.add("");
                    runLuckPass(passes, names, index + 1, texts, original);
                });
    }


    /**
     * 裁彙總句區域放大：橫向遊戲彙總句在左下角小字（已開啟X件…），
     * 裁 x 0~48%、y 74~100% 放大約 2.5 倍；直向裁底部 30% 全寬放大 2 倍。
     */
    private Bitmap cropSummaryScaled(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            boolean landscape = w >= h;
            int cropW = landscape ? Math.max(1, (int) (w * 0.48)) : w;
            int cropH = Math.max(1, (int) (h * (landscape ? 0.26 : 0.30)));
            int x = 0;
            int y = Math.max(0, h - cropH);
            Bitmap crop = Bitmap.createBitmap(src, x, y, cropW, cropH);
            float scale = landscape ? 2.5f : 2.0f;
            int targetW = Math.min(2600, Math.round(cropW * scale));
            if (targetW <= cropW) return crop;
            float realScale = (float) targetW / cropW;
            Bitmap scaled = Bitmap.createScaledBitmap(
                    crop, targetW, Math.max(1, Math.round(cropH * realScale)), true);
            if (scaled != crop) crop.recycle();
            return scaled;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 裁右上角放大辨識「精華積分」錨點（全圖 OCR 常讀不到右上角小字）。 */
    private Bitmap cropTopRightScaled(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            int cropW = Math.max(1, (int) (w * 0.22));
            int cropH = Math.max(1, (int) (h * 0.27));
            int x = Math.max(0, w - cropW);
            int y = Math.min(Math.max(0, (int) (h * 0.03)), Math.max(0, h - cropH));
            Bitmap crop = Bitmap.createBitmap(src, x, y, cropW, cropH);
            int targetW = 900;
            if (cropW >= targetW) return crop;
            float scale = (float) targetW / cropW;
            Bitmap scaled = Bitmap.createScaledBitmap(
                    crop, targetW, Math.max(1, (int) (cropH * scale)), true);
            if (scaled != crop) crop.recycle();
            return scaled;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        AppState.get().removeListener(this);
        LuckState.get().removeListener(this);
        CaptureService.removeStateListener(this);
        hideDeleteTarget();
        if (rootView != null && wm != null) {
            try { wm.removeView(rootView); } catch (Throwable ignored) {}
        }
        if (recognizer != null) recognizer.close();
        if (chineseRecognizer != null) chineseRecognizer.close();
        super.onDestroy();
    }
}
