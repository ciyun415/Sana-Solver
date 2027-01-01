package uk.ciyun.sanasolver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 懸浮窗：可拖曳雲朵泡泡，點開緊湊面板（可切小/中）顯示建議、截圖 OCR、手動紀錄。
 *
 * 重點設計（1.0.2）：
 * - FLAG_NOT_FOCUSABLE：不搶輸入焦點，其他 App 的系統鍵盤可正常開啟；
 *   面板手動輸入改用內建數字小鍵盤，不依賴系統 IME。
 * - 泡泡與面板標題列可拖曳移動，位置夾在螢幕內並記住。
 * - 截圖識別前先隱藏整個懸浮窗、等新幀再 OCR，避免擋住紀錄/截到自己。
 */
public class OverlayService extends Service implements AppState.Listener, CaptureService.StateListener {

    private WindowManager wm;
    private View rootView;
    private WindowManager.LayoutParams params;
    private LinearLayout bubbleLayout;
    private TextView bubbleView;
    private LinearLayout panelLayout;
    private TextView panelResult;
    private LinearLayout historyContainer;
    private ScrollView historyScroll;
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
            AppState.get().addListener(this);
            CaptureService.addStateListener(this);
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            SharedPreferences p = getSharedPreferences("sana_solver", MODE_PRIVATE);
            smallMode = p.getBoolean("overlay_small", true);
            buildViews(p.getInt("overlay_x", dp(16)), p.getInt("overlay_y", dp(120)));
            running = true;
            lastError = null;
            toast("懸浮窗已開啟，點雲朵展開、拖曳可移動");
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
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        b.setLayoutParams(lp);
        return b;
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
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("☁️ 紗奈解題", 15, Color.WHITE);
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
        Button closeBtn = smallButton("✕");
        closeBtn.setOnClickListener(v -> stopSelf());
        titleRow.addView(closeBtn);
        panelLayout.addView(titleRow);

        panelResult = label("", 14, 0xFFFFD479);
        panelResult.setPadding(0, dp(2), 0, dp(2));
        panelLayout.addView(panelResult);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button ocrBtn = smallButton("📷 識別");
        ocrBtn.setOnClickListener(v -> runOcr());
        actionRow.addView(ocrBtn, new LinearLayout.LayoutParams(0, dp(34), 1.15f));
        Button clearBtn = smallButton("清空");
        clearBtn.setOnClickListener(v -> {
            // 新的一局：已套用與待確認一起清，避免舊待確認套到新局
            clearPending();
            AppState.get().clearHistory();
            refresh();
        });
        actionRow.addView(clearBtn, new LinearLayout.LayoutParams(0, dp(34), 0.85f));
        settingsBtn = smallButton("⚙ 設定");
        settingsBtn.setOnClickListener(v -> {
            boolean show = settingsLayout.getVisibility() != View.VISIBLE;
            settingsLayout.setVisibility(show ? View.VISIBLE : View.GONE);
            settingsBtn.setText(show ? "⚙ 收起" : "⚙ 設定");
            clampToScreen();
        });
        actionRow.addView(settingsBtn, new LinearLayout.LayoutParams(0, dp(34), 1f));
        panelLayout.addView(actionRow);

        // 螢幕擷取失效警告（1.0.7）：單一 App 授權切換後失效時顯示，
        // 與主畫面卡片同步，不再只跳 Toast 讓使用者猜。
        captureWarningLayout = new LinearLayout(this);
        captureWarningLayout.setOrientation(LinearLayout.VERTICAL);
        captureWarningLayout.setBackground(roundedBg(0xFF4A2626, 10));
        captureWarningLayout.setPadding(dp(8), dp(6), dp(8), dp(6));
        TextView captureWarningText = label(
                "螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕",
                13, 0xFFFFC9C9);
        captureWarningLayout.addView(captureWarningText);
        Button reauthBtn = smallButton("回主程式重新授權");
        reauthBtn.setOnClickListener(v -> openMainForCapture());
        captureWarningLayout.addView(reauthBtn,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));
        captureWarningLayout.setVisibility(View.GONE);
        panelLayout.addView(captureWarningLayout);

        // 緊湊設定列（預設收合）：位數 / 可否重複 / 首位可否 0，
        // 直接改 AppState，與主畫面同步並持久化，不用回主畫面。
        settingsLayout = buildSettingsLayout();
        settingsLayout.setVisibility(View.GONE);
        panelLayout.addView(settingsLayout);

        // OCR 確認區
        ocrContainer = new LinearLayout(this);
        ocrContainer.setOrientation(LinearLayout.VERTICAL);
        panelLayout.addView(ocrContainer);

        // 手動新增（點欄位用內建鍵盤輸入）
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        guessField = inputField(0);
        aField = inputField(1);
        bField = inputField(2);
        addRow.addView(guessField, new LinearLayout.LayoutParams(0, dp(38), 2.2f));
        addRow.addView(aField, new LinearLayout.LayoutParams(0, dp(38), 1f));
        addRow.addView(bField, new LinearLayout.LayoutParams(0, dp(38), 1f));
        Button addBtn = smallButton("新增");
        addBtn.setOnClickListener(v -> manualAdd());
        addRow.addView(addBtn);
        panelLayout.addView(addRow);

        keypadLayout = buildKeypad();
        keypadLayout.setVisibility(View.GONE);
        panelLayout.addView(keypadLayout);

        // 歷史紀錄（可捲動，點 ✕ 刪除）
        historyScroll = new ScrollView(this);
        historyContainer = new LinearLayout(this);
        historyContainer.setOrientation(LinearLayout.VERTICAL);
        historyScroll.addView(historyContainer);
        panelLayout.addView(historyScroll);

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
        clampToScreen();
    }

    private TextView inputField(int index) {
        TextView t = label("", 15, Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setBackground(roundedBg(0xFF2E2E44, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            activeField = index;
            keypadLayout.setVisibility(View.VISIBLE);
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
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                lp.setMargins(dp(2), dp(2), dp(2), dp(2));
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> onKeypadKey(key));
                row.addView(b);
            }
            pad.addView(row);
        }
        return pad;
    }

    private void onKeypadKey(String key) {
        int digits = AppState.get().digits;
        if ("收起".equals(key)) {
            keypadLayout.setVisibility(View.GONE);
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

    private void applyPanelSize() {
        int width = dp(smallMode ? 238 : 302);
        panelLayout.setLayoutParams(new LinearLayout.LayoutParams(
                width, LinearLayout.LayoutParams.WRAP_CONTENT));
        historyScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(smallMode ? 92 : 150)));
        sizeBtn.setText(smallMode ? "放大" : "縮小");
        clampToScreen();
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
            digitBtns[i].setOnClickListener(v -> {
                AppState st = AppState.get();
                applyOverlaySettings(d, st.allowRepeat, st.allowLeadingZero);
            });
            digitRow.addView(digitBtns[i],
                    new LinearLayout.LayoutParams(0, dp(32), 1f));
        }
        box.addView(digitRow);

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        repeatBtn = smallButton("");
        repeatBtn.setOnClickListener(v -> {
            AppState st = AppState.get();
            applyOverlaySettings(st.digits, !st.allowRepeat, st.allowLeadingZero);
        });
        toggleRow.addView(repeatBtn, new LinearLayout.LayoutParams(0, dp(32), 1f));
        leadingZeroBtn = smallButton("");
        leadingZeroBtn.setOnClickListener(v -> {
            AppState st = AppState.get();
            applyOverlaySettings(st.digits, st.allowRepeat, !st.allowLeadingZero);
        });
        toggleRow.addView(leadingZeroBtn,
                new LinearLayout.LayoutParams(0, dp(32), 1f));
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
                        params.x = startX + dx;
                        params.y = startY + dy;
                        clampToScreen();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!moved && onTap != null
                            && e.getAction() == MotionEvent.ACTION_UP) {
                        onTap.run();
                    }
                    if (moved) savePosition();
                    return true;
                default:
                    return false;
            }
        }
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
        int viewW = rootView.getWidth() > 0 ? rootView.getWidth() : dp(302);
        int viewH = rootView.getHeight() > 0 ? rootView.getHeight() : dp(400);
        params.x = Math.max(0, Math.min(params.x, Math.max(0, screenW - viewW)));
        params.y = Math.max(0, Math.min(params.y, Math.max(0, screenH - viewH)));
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
        if (captureWarningLayout == null) return;
        captureWarningLayout.setVisibility(CaptureService.hasCaptureMethod()
                ? View.GONE : View.VISIBLE);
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
        clampToScreen();
    }

    private void runOcr() {
        if (!CaptureService.hasCaptureMethod()) {
            refreshCaptureWarning();
            toastLong("螢幕擷取已失效，請回主程式重新授權，建議選整個螢幕");
            return;
        }
        // 先完全隱藏懸浮窗（泡泡+面板），等新幀再截，避免擋住紀錄或截到自己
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
            clampToScreen();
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
        clampToScreen();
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
    }

    @Override
    public void onStateChanged() {
        if (panelLayout != null && panelLayout.getVisibility() == View.VISIBLE) refresh();
    }

    @Override
    public void onDestroy() {
        running = false;
        AppState.get().removeListener(this);
        CaptureService.removeStateListener(this);
        if (rootView != null && wm != null) {
            try { wm.removeView(rootView); } catch (Throwable ignored) {}
        }
        if (recognizer != null) recognizer.close();
        super.onDestroy();
    }
}
