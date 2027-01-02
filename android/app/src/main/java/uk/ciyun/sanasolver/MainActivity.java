package uk.ciyun.sanasolver;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 主畫面：權限引導＋分頁（破譯助手／珍寶試算），兩分頁與懸浮窗共用狀態。 */
public class MainActivity extends Activity implements AppState.Listener,
        CaptureService.StateListener, LuckState.Listener {

    public static final String EXTRA_OPEN_CAPTURE = "open_capture";

    private static final int REQ_CAPTURE = 1001;

    private LinearLayout overlayCard;
    private LinearLayout captureCard;
    private TextView resultText;
    private LinearLayout historyContainer;
    private Spinner digitsSpinner;
    private Switch repeatSwitch;
    private Switch leadingZeroSwitch;
    private EditText guessInput;
    private EditText aInput;
    private EditText bInput;
    private boolean syncingUi = false;
    private TextView overlayStatus;
    private TextView captureStatus;
    // 分頁與珍寶試算
    private Button tabSolverBtn;
    private Button tabLuckBtn;
    private LinearLayout solverPage;
    private LinearLayout luckPage;
    private Spinner luckPoolSpinner;
    private final EditText[] luckInputs = new EditText[LuckState.FIELD_COUNT];
    private Switch luckNrSwitch;
    private TextView luckNrNote;
    private Switch luckCsSwitch;
    private Switch luckCaSwitch;
    private TextView luckResult;
    private LinearLayout luckHistoryContainer;
    private boolean syncingLuck = false;
    // 檢查更新（只有使用者點按鈕才連 GitHub，不自動/背景檢查）
    private Button updateBtn;
    private TextView updateStatus;
    private boolean checkingUpdate = false;
    private boolean activityDestroyed = false;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppState.get().init(this);
        LuckState.get().init(this);
        buildUi();
        AppState.get().addListener(this);
        LuckState.get().addListener(this);
        CaptureService.addStateListener(this);
        refresh();
        refreshTabs();
        refreshLuckUi();
        handleOpenCaptureIntent(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshPermissionCards();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenCaptureIntent(intent);
    }

    /** 懸浮窗「回主程式重新授權」跳回來時，直接開系統授權對話框。 */
    private void handleOpenCaptureIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_CAPTURE, false)
                && !CaptureService.hasCaptureMethod()) {
            intent.removeExtra(EXTRA_OPEN_CAPTURE);
            resultText.postDelayed(this::requestCapture, 300);
        }
    }

    @Override
    public void onCaptureStateChanged(boolean authorized) {
        // 授權失效（單一 App 切換等）立刻同步卡片，不要等 onResume
        refreshPermissionCards();
    }

    @Override
    protected void onDestroy() {
        activityDestroyed = true;
        AppState.get().removeListener(this);
        LuckState.get().removeListener(this);
        CaptureService.removeStateListener(this);
        super.onDestroy();
    }

    private TextView label(String text, int sizeSp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sizeSp);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private Button bigButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        lp.setMargins(0, dp(6), 0, dp(6));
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

    private LinearLayout.LayoutParams spacedWrapLp(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(3), dp(2), dp(3), dp(2));
        return lp;
    }

    private LinearLayout.LayoutParams startMarginLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(6), dp(2), 0, dp(2));
        return lp;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        root.addView(label("紗奈解題助手 ☁️", 24, true));
        root.addView(label("破譯助手：1A2B 解題，算候選與建議下一猜。"
                + "珍寶試算：第五人格精華歐非單池計算。"
                + "開啟懸浮窗後可在遊戲畫面上截圖識別。", 14, false));

        // 分頁切換（與懸浮窗共用，記住上次停留分頁）
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabSolverBtn = new Button(this);
        tabSolverBtn.setText("破譯助手");
        tabSolverBtn.setTextSize(16);
        tabSolverBtn.setAllCaps(false);
        tabSolverBtn.setOnClickListener(v -> LuckState.get().setTab(LuckState.TAB_SOLVER));
        tabRow.addView(tabSolverBtn, spacedLp(52, 1));
        tabLuckBtn = new Button(this);
        tabLuckBtn.setText("珍寶試算");
        tabLuckBtn.setTextSize(16);
        tabLuckBtn.setAllCaps(false);
        tabLuckBtn.setOnClickListener(v -> LuckState.get().setTab(LuckState.TAB_LUCK));
        tabRow.addView(tabLuckBtn, spacedLp(52, 1));
        root.addView(tabRow);

        // 權限卡：懸浮窗
        overlayCard = new LinearLayout(this);
        overlayCard.setOrientation(LinearLayout.VERTICAL);
        overlayCard.addView(label("步驟 1：懸浮窗權限", 16, true));
        Button overlayPermBtn = bigButton("開啟懸浮窗權限設定");
        overlayPermBtn.setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });
        overlayCard.addView(overlayPermBtn);
        root.addView(overlayCard);

        // 權限卡：螢幕擷取
        captureCard = new LinearLayout(this);
        captureCard.setOrientation(LinearLayout.VERTICAL);
        captureCard.addView(label("步驟 2：螢幕擷取授權（截圖 OCR 用）", 16, true));
        TextView captureHint = label("授權時請選「整個螢幕」，不要選單一 App；"
                + "選單一 App 切換畫面後授權會失效，要重新授權。", 14, false);
        captureHint.setTextColor(0xFFB3261E);
        captureCard.addView(captureHint);
        Button captureBtn = bigButton("啟動螢幕擷取授權");
        captureBtn.setOnClickListener(v -> requestCapture());
        captureCard.addView(captureBtn);
        TextView a11yHint = label("或啟用無障礙截圖：系統設定啟用一次後長期有效，"
                + "截圖不用每次授權。只在按識別時截圖做離線 OCR，"
                + "不讀畫面內容、不收集資料。", 14, false);
        captureCard.addView(a11yHint);
        Button a11yBtn = bigButton("開啟無障礙設定（啟用紗奈解題助手）");
        a11yBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (Throwable t) {
                toast("無法開啟無障礙設定，請到系統設定手動啟用");
            }
        });
        captureCard.addView(a11yBtn);
        root.addView(captureCard);
        captureStatus = label("", 14, false);
        root.addView(captureStatus);

        Button startOverlayBtn = bigButton("開啟懸浮窗");
        overlayStatus = label("", 14, false);
        startOverlayBtn.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                overlayStatus.setText("尚未取得懸浮窗權限，請先完成步驟 1");
                toast("請先開啟懸浮窗權限");
                refreshPermissionCards();
                return;
            }
            try {
                Intent intent = new Intent(this, OverlayService.class);
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(intent);
                } else {
                    startService(intent);
                }
                overlayStatus.setText("正在開啟懸浮窗…");
                // 稍等服務起來，確認真的顯示了才報成功
                overlayStatus.postDelayed(() -> {
                    if (OverlayService.isRunning()) {
                        overlayStatus.setText("懸浮窗運行中，切到遊戲畫面點雲朵");
                    } else {
                        String err = OverlayService.lastError();
                        overlayStatus.setText("懸浮窗開啟失敗"
                                + (err != null ? "：" + err : "，請再按一次或重開 App"));
                    }
                }, 1200);
            } catch (Throwable t) {
                overlayStatus.setText("懸浮窗開啟失敗：" + t.getMessage());
                toast("懸浮窗開啟失敗：" + t.getMessage());
            }
        });
        root.addView(startOverlayBtn);
        root.addView(overlayStatus);

        Button stopBtn = bigButton("關閉懸浮窗與擷取");
        stopBtn.setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            stopService(new Intent(this, CaptureService.class));
            if (overlayStatus != null) overlayStatus.setText("懸浮窗已關閉");
            refreshPermissionCards();
            resultText.postDelayed(this::refreshPermissionCards, 600);
        });
        root.addView(stopBtn);

        // 檢查更新：顯示目前版本，點按鈕才連 GitHub 查最新 Release
        root.addView(label("目前版本 " + currentVersionName(), 14, false));
        updateBtn = bigButton("檢查更新");
        updateBtn.setOnClickListener(v -> checkForUpdate());
        root.addView(updateBtn);
        updateStatus = label("", 14, false);
        root.addView(updateStatus);

        // 破譯助手分頁
        solverPage = new LinearLayout(this);
        solverPage.setOrientation(LinearLayout.VERTICAL);
        root.addView(solverPage);

        // 題目設定
        solverPage.addView(label("題目設定", 18, true));
        LinearLayout digitsRow = new LinearLayout(this);
        digitsRow.setOrientation(LinearLayout.HORIZONTAL);
        digitsRow.setGravity(Gravity.CENTER_VERTICAL);
        digitsRow.addView(label("數字位數：", 15, false));
        digitsSpinner = new Spinner(this);
        digitsSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"3 位", "4 位", "5 位", "6 位"}));
        digitsRow.addView(digitsSpinner, startMarginLp());
        solverPage.addView(digitsRow);

        repeatSwitch = new Switch(this);
        repeatSwitch.setText("數字可重複");
        repeatSwitch.setTextSize(15);
        repeatSwitch.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT) {
            { setMargins(0, dp(4), 0, dp(4)); }
        });
        solverPage.addView(repeatSwitch);

        leadingZeroSwitch = new Switch(this);
        leadingZeroSwitch.setText("首位可為 0");
        leadingZeroSwitch.setTextSize(15);
        leadingZeroSwitch.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT) {
            { setMargins(0, dp(4), 0, dp(4)); }
        });
        solverPage.addView(leadingZeroSwitch);

        android.widget.AdapterView.OnItemSelectedListener spinnerListener =
                new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(android.widget.AdapterView<?> parent,
                                               android.view.View view, int pos, long id) {
                        applySettingsFromUi();
                    }

                    @Override
                    public void onNothingSelected(android.widget.AdapterView<?> parent) {}
                };
        digitsSpinner.setOnItemSelectedListener(spinnerListener);
        repeatSwitch.setOnCheckedChangeListener((v, checked) -> applySettingsFromUi());
        leadingZeroSwitch.setOnCheckedChangeListener((v, checked) -> applySettingsFromUi());

        // 結果
        solverPage.addView(label("解題結果", 18, true));
        resultText = label("", 17, true);
        resultText.setTextColor(0xFF5B4BC4);
        solverPage.addView(resultText);

        // 手動新增紀錄
        solverPage.addView(label("手動新增歷史紀錄", 18, true));
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        guessInput = numberInput("猜測");
        aInput = numberInput("A");
        bInput = numberInput("B");
        addRow.addView(guessInput, spacedLp(52, 2.2f));
        addRow.addView(aInput, spacedLp(52, 1f));
        addRow.addView(bInput, spacedLp(52, 1f));
        Button addBtn = new Button(this);
        addBtn.setText("新增");
        addBtn.setAllCaps(false);
        addBtn.setOnClickListener(v -> manualAdd());
        addRow.addView(addBtn, spacedLp(52, 1.2f));
        solverPage.addView(addRow);

        LinearLayout historyTitleRow = new LinearLayout(this);
        historyTitleRow.setOrientation(LinearLayout.HORIZONTAL);
        historyTitleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView historyTitle = label("歷史紀錄", 18, true);
        historyTitleRow.addView(historyTitle, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button clearBtn = new Button(this);
        clearBtn.setText("清空");
        clearBtn.setAllCaps(false);
        clearBtn.setOnClickListener(v -> AppState.get().clearHistory());
        historyTitleRow.addView(clearBtn, startMarginLp());
        solverPage.addView(historyTitleRow);

        historyContainer = new LinearLayout(this);
        historyContainer.setOrientation(LinearLayout.VERTICAL);
        solverPage.addView(historyContainer);

        // 珍寶試算分頁
        luckPage = buildLuckPage();
        root.addView(luckPage);

        setContentView(scroll);
    }

    // ---- 分頁與珍寶試算（主畫面）----

    private void refreshTabs() {
        if (tabSolverBtn == null) return;
        boolean luck = LuckState.get().tab == LuckState.TAB_LUCK;
        solverPage.setVisibility(luck ? android.view.View.GONE : android.view.View.VISIBLE);
        luckPage.setVisibility(luck ? android.view.View.VISIBLE : android.view.View.GONE);
        tabSolverBtn.setBackgroundColor(luck ? 0xFFE3E0F5 : 0xFF5B4BC4);
        tabSolverBtn.setTextColor(luck ? 0xFF333344 : Color.WHITE);
        tabLuckBtn.setBackgroundColor(luck ? 0xFF5B4BC4 : 0xFFE3E0F5);
        tabLuckBtn.setTextColor(luck ? Color.WHITE : 0xFF333344);
    }

    private LinearLayout buildLuckPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.addView(label("珍寶試算（單池）", 18, true));
        page.addView(label("輸入抽數、稀世、奇珍即時計算歐非分數，公式與網頁版相同。"
                + "懸浮窗珍寶分頁可截圖識別彙總句自動填入。"
                + "不重複件數留空只算稀有度，填了改用稀有度40%＋不重複效率30%＋收集進度30%。",
                14, false));

        LinearLayout poolRow = new LinearLayout(this);
        poolRow.setOrientation(LinearLayout.HORIZONTAL);
        poolRow.setGravity(Gravity.CENTER_VERTICAL);
        poolRow.addView(label("池別：", 15, false));
        luckPoolSpinner = new Spinner(this);
        luckPoolSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                LuckCalculator.POOL_NAMES));
        luckPoolSpinner.setOnItemSelectedListener(
                new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(android.widget.AdapterView<?> parent,
                                               android.view.View view, int pos, long id) {
                        if (!syncingLuck) {
                            LuckState.get().setPool(LuckCalculator.POOL_IDS[pos]);
                        }
                    }

                    @Override
                    public void onNothingSelected(android.widget.AdapterView<?> parent) {}
                });
        poolRow.addView(luckPoolSpinner, startMarginLp());
        page.addView(poolRow);

        page.addView(luckFieldRow(new int[]{LuckState.F_N, LuckState.F_S, LuckState.F_A},
                new String[]{"抽數", "稀世", "奇珍"}));
        page.addView(luckFieldRow(new int[]{LuckState.F_TS, LuckState.F_US},
                new String[]{"稀世總件數", "稀世不重複（選填）"}));
        page.addView(luckFieldRow(new int[]{LuckState.F_TA, LuckState.F_UA},
                new String[]{"奇珍總件數", "奇珍不重複（選填）"}));

        luckNrSwitch = new Switch(this);
        luckNrSwitch.setText("相同稀有度完全解鎖前不會重複");
        luckNrSwitch.setTextSize(15);
        luckNrSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (!syncingLuck) LuckState.get().setNr(checked);
        });
        luckNrSwitch.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT) {
            { setMargins(0, dp(4), 0, dp(4)); }
        });
        page.addView(luckNrSwitch);
        luckNrNote = label("深淵珍寶／記憶珍寶・舊賽季固定保證不重複，"
                + "不重複件數自動推導、不用填。舊賽季總件數鎖定稀世 45／奇珍 210。",
                14, false);
        page.addView(luckNrNote);

        LinearLayout completeRow = new LinearLayout(this);
        completeRow.setOrientation(LinearLayout.HORIZONTAL);
        luckCsSwitch = new Switch(this);
        luckCsSwitch.setText("已收集完畢稀世");
        luckCsSwitch.setTextSize(15);
        luckCsSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (!syncingLuck) LuckState.get().setCs(checked);
        });
        completeRow.addView(luckCsSwitch, spacedWrapLp(1));
        luckCaSwitch = new Switch(this);
        luckCaSwitch.setText("已收集完畢奇珍");
        luckCaSwitch.setTextSize(15);
        luckCaSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (!syncingLuck) LuckState.get().setCa(checked);
        });
        completeRow.addView(luckCaSwitch, spacedWrapLp(1));
        page.addView(completeRow);

        luckResult = label("", 17, true);
        page.addView(luckResult);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button saveBtn = new Button(this);
        saveBtn.setText("保存紀錄");
        saveBtn.setAllCaps(false);
        saveBtn.setOnClickListener(v -> toast(LuckState.get().saveRecord()
                ? "已保存到本機歷史" : "請先輸入合法數字算出分數"));
        actionRow.addView(saveBtn, spacedLp(52, 1));
        Button clearBtn = new Button(this);
        clearBtn.setText("清空輸入");
        clearBtn.setAllCaps(false);
        clearBtn.setOnClickListener(v -> LuckState.get().clearInputs());
        actionRow.addView(clearBtn, spacedLp(52, 1));
        page.addView(actionRow);

        LinearLayout histTitleRow = new LinearLayout(this);
        histTitleRow.setOrientation(LinearLayout.HORIZONTAL);
        histTitleRow.setGravity(Gravity.CENTER_VERTICAL);
        histTitleRow.addView(label("本機歷史（最近 20 筆）", 18, true),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button clearHistBtn = new Button(this);
        clearHistBtn.setText("清空歷史");
        clearHistBtn.setAllCaps(false);
        clearHistBtn.setOnClickListener(v -> LuckState.get().clearHistory());
        histTitleRow.addView(clearHistBtn, startMarginLp());
        page.addView(histTitleRow);

        luckHistoryContainer = new LinearLayout(this);
        luckHistoryContainer.setOrientation(LinearLayout.VERTICAL);
        page.addView(luckHistoryContainer);
        page.addView(label("歷史只存這台裝置、不上傳。多池計算與雲端同步請用網頁版 "
                + "app.ciyun.uk/idv。", 13, false));
        return page;
    }

    private LinearLayout luckFieldRow(int[] indexes, String[] labels) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < indexes.length; i++) {
            final int index = indexes[i];
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(label(labels[i], 13, false));
            EditText input = numberInput(index == LuckState.F_US
                    || index == LuckState.F_UA ? "留空" : "0");
            input.setFilters(new InputFilter[]{
                    new InputFilter.LengthFilter(index <= LuckState.F_A ? 7 : 4)});
            input.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

                @Override
                public void onTextChanged(CharSequence s, int a, int b, int c) {}

                @Override
                public void afterTextChanged(Editable s) {
                    if (!syncingLuck) LuckState.get().setField(index, s.toString());
                }
            });
            luckInputs[index] = input;
            col.addView(input, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(dp(3), dp(2), dp(3), dp(2));
            row.addView(col, lp);
        }
        return row;
    }

    private void refreshLuckUi() {
        if (luckPage == null) return;
        LuckState st = LuckState.get();
        LuckCalculator.Result r = st.result();
        boolean memory = "memory".equals(st.pool);
        syncingLuck = true;
        luckPoolSpinner.setSelection(LuckCalculator.poolIndex(st.pool));
        for (int i = 0; i < LuckState.FIELD_COUNT; i++) {
            String display = st.field(i);
            if (i == LuckState.F_US && r.derivedUs != null
                    && (r.guaranteed || st.cs)) {
                display = String.valueOf(r.derivedUs);
            }
            if (i == LuckState.F_UA && r.derivedUa != null
                    && (r.guaranteed || st.ca)) {
                display = String.valueOf(r.derivedUa);
            }
            if (!luckInputs[i].getText().toString().equals(display)) {
                luckInputs[i].setText(display);
            }
        }
        luckInputs[LuckState.F_TS].setEnabled(!memory);
        luckInputs[LuckState.F_TA].setEnabled(!memory);
        luckInputs[LuckState.F_US].setEnabled(!r.guaranteed && !st.cs);
        luckInputs[LuckState.F_UA].setEnabled(!r.guaranteed && !st.ca);
        boolean fixed = LuckCalculator.isFixedGuaranteed(st.pool);
        luckNrSwitch.setVisibility(fixed ? android.view.View.GONE
                : android.view.View.VISIBLE);
        luckNrNote.setVisibility(fixed ? android.view.View.VISIBLE
                : android.view.View.GONE);
        luckNrSwitch.setChecked(st.nr);
        luckCsSwitch.setChecked(st.cs);
        luckCaSwitch.setChecked(st.ca);
        syncingLuck = false;

        if (r.invalid) {
            luckResult.setText("⚠ " + r.error + "，尚未計分");
            luckResult.setTextColor(0xFFB3261E);
        } else if (!r.hasScore) {
            luckResult.setText("輸入抽數、稀世、奇珍後即時計算");
            luckResult.setTextColor(0xFF5B4BC4);
        } else {
            LuckCalculator.Input in = st.input();
            StringBuilder sb = new StringBuilder();
            sb.append(r.score).append(" 分・").append(r.label())
                    .append("（").append(LuckCalculator.poolName(st.pool))
                    .append(" ").append(in.n).append("抽 稀世").append(in.s)
                    .append(" 奇珍").append(in.a).append("）");
            if (r.rarityOnly()) {
                sb.append("\n只算稀有度 ").append(r.rarity)
                        .append("（填不重複件數後改用 40/30/30 公式）");
            } else {
                sb.append("\n稀有度 ").append(r.rarity)
                        .append("／不重複效率 ").append(r.eff)
                        .append("／收集進度 ").append(r.coll);
            }
            luckResult.setText(sb.toString());
            luckResult.setTextColor(0xFF5B4BC4);
        }

        luckHistoryContainer.removeAllViews();
        if (st.history.isEmpty()) {
            luckHistoryContainer.addView(label("尚無紀錄", 14, false));
        }
        for (LuckState.HistoryEntry h : st.history) {
            luckHistoryContainer.addView(label("・" + h.display(), 14, false));
        }
    }

    @Override
    public void onLuckChanged() {
        refreshTabs();
        refreshLuckUi();
    }

    private EditText numberInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setGravity(Gravity.CENTER);
        return e;
    }

    private void applySettingsFromUi() {
        if (syncingUi) return;
        int digits = digitsSpinner.getSelectedItemPosition() + 3;
        AppState.get().setSettings(digits, repeatSwitch.isChecked(),
                leadingZeroSwitch.isChecked());
    }

    private void manualAdd() {
        AppState st = AppState.get();
        String guess = guessInput.getText().toString().trim();
        String aText = aInput.getText().toString().trim();
        String bText = bInput.getText().toString().trim();
        if (guess.length() != st.digits || aText.isEmpty() || bText.isEmpty()) {
            toast("請輸入 " + st.digits + " 位猜測與 A/B");
            return;
        }
        try {
            int a = Integer.parseInt(aText);
            int b = Integer.parseInt(bText);
            if (a + b > st.digits) {
                toast("A+B 不能超過位數");
                return;
            }
            if (st.addRecord(new Solver.Record(guess, a, b))) {
                guessInput.setText("");
                aInput.setText("");
                bInput.setText("");
            } else {
                toast("紀錄重複或位數不符");
            }
        } catch (NumberFormatException e) {
            toast("A/B 請輸入數字");
        }
    }

    private void requestCapture() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 2001);
        }
        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAPTURE) return;
        if (resultCode != RESULT_OK || data == null) {
            toast("未授權螢幕擷取");
            return;
        }
        Intent service = new Intent(this, CaptureService.class);
        service.putExtra("resultCode", resultCode);
        service.putExtra("data", data);
        if (Build.VERSION.SDK_INT >= 26) {
            startForegroundService(service);
        } else {
            startService(service);
        }
        // 不先假報成功：等服務真的建立投影後再確認狀態
        resultText.postDelayed(() -> {
            refreshPermissionCards();
            if (CaptureService.isRunning()) {
                toast("螢幕擷取已啟動");
            } else {
                String reason = CaptureService.lastInvalidReason();
                toast("螢幕擷取啟動失敗" + (reason != null ? "：" + reason : "")
                        + "，請重新授權並選整個螢幕");
            }
        }, 800);
    }

    private void refreshPermissionCards() {
        if (overlayCard == null) return;
        overlayCard.setVisibility(Settings.canDrawOverlays(this)
                ? android.view.View.GONE : android.view.View.VISIBLE);
        boolean a11yOk = ScreenshotAccessibilityService.isAvailable();
        boolean captureOk = CaptureService.hasCaptureMethod();
        captureCard.setVisibility(captureOk
                ? android.view.View.GONE : android.view.View.VISIBLE);
        if (captureStatus != null) {
            if (captureOk) {
                captureStatus.setText(a11yOk
                        ? "螢幕擷取：無障礙截圖已啟用（不用每次授權）"
                        : "螢幕擷取：已授權（整個螢幕或單一 App 皆以實際可用為準）");
                captureStatus.setTextColor(0xFF2E7D32);
            } else {
                String reason = CaptureService.lastInvalidReason();
                captureStatus.setText("螢幕擷取：未授權"
                        + (reason != null ? "（" + reason + "）" : "")
                        + "，請完成步驟 2 並選整個螢幕");
                captureStatus.setTextColor(0xFFB3261E);
            }
        }
    }

    private void refresh() {
        AppState st = AppState.get();
        syncingUi = true;
        digitsSpinner.setSelection(st.digits - 3);
        repeatSwitch.setChecked(st.allowRepeat);
        leadingZeroSwitch.setChecked(st.allowLeadingZero);
        syncingUi = false;

        StringBuilder sb = new StringBuilder(st.resultSummary());
        if (st.result != null && !st.result.candidates.isEmpty()
                && st.result.candidateCount > 1) {
            sb.append("\n候選：");
            for (String c : st.result.candidates) sb.append(c).append(' ');
        }
        resultText.setText(sb.toString().trim());

        historyContainer.removeAllViews();
        if (st.history.isEmpty()) {
            historyContainer.addView(label("尚無紀錄", 14, false));
        }
        for (int i = 0; i < st.history.size(); i++) {
            final int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = label((i + 1) + ". " + st.history.get(i).toString(), 15, false);
            row.addView(t, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button del = new Button(this);
            del.setText("刪除");
            del.setAllCaps(false);
            del.setOnClickListener(v -> AppState.get().removeRecord(index));
            row.addView(del, startMarginLp());
            historyContainer.addView(row);
        }
        refreshPermissionCards();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** 目前版本名（從 PackageManager 讀，不寫死）。 */
    private String currentVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : "未知";
        } catch (Throwable t) {
            return "未知";
        }
    }

    /**
     * 檢查更新：只有使用者點按鈕才連網，背景執行緒查 GitHub 最新 Release，
     * 結果回主執行緒顯示；連點不重複發請求，Activity 銷毀後不回呼 UI。
     */
    private void checkForUpdate() {
        if (checkingUpdate) return;
        checkingUpdate = true;
        if (updateBtn != null) {
            updateBtn.setEnabled(false);
            updateBtn.setText("檢查中…");
        }
        if (updateStatus != null) updateStatus.setText("正在向 GitHub 查詢最新版本…");
        final String current = currentVersionName();
        new Thread(() -> {
            String tag = null;
            String downloadUrl = null;
            String error = null;
            HttpURLConnection conn = null;
            try {
                URL url = new URL(
                        "https://api.github.com/repos/ciyun415/Sana-Solver/releases/latest");
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("User-Agent", "SanaSolver-Android/" + current);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new IllegalStateException("GitHub 回應 HTTP " + code);
                }
                StringBuilder body = new StringBuilder();
                try (InputStream in = conn.getInputStream();
                     BufferedReader reader = new BufferedReader(
                             new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                }
                JSONObject json = new JSONObject(body.toString());
                tag = json.optString("tag_name", "").trim();
                if (tag.isEmpty()) {
                    throw new IllegalStateException("GitHub 回應缺少版本號");
                }
                downloadUrl = json.optString("html_url", "").trim();
                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset == null) continue;
                        String name = asset.optString("name", "");
                        String assetUrl = asset.optString("browser_download_url", "").trim();
                        if (name.toLowerCase().endsWith(".apk") && !assetUrl.isEmpty()) {
                            downloadUrl = assetUrl;
                            break;
                        }
                    }
                }
            } catch (Throwable t) {
                String msg = t.getMessage();
                error = (msg == null || msg.trim().isEmpty())
                        ? t.getClass().getSimpleName() : msg.trim();
            } finally {
                if (conn != null) conn.disconnect();
            }
            final String fTag = tag;
            final String fDownloadUrl = downloadUrl;
            final String fError = error;
            runOnUiThread(() -> {
                checkingUpdate = false;
                if (activityDestroyed || isFinishing() || isDestroyed()) return;
                if (updateBtn != null) {
                    updateBtn.setEnabled(true);
                    updateBtn.setText("檢查更新");
                }
                if (fError != null || fTag == null) {
                    String text = "檢查失敗，請確認網路後再試"
                            + (fError != null ? "（" + fError + "）" : "");
                    if (updateStatus != null) updateStatus.setText(text);
                    new AlertDialog.Builder(this)
                            .setTitle("檢查更新")
                            .setMessage(text)
                            .setPositiveButton("知道了", null)
                            .show();
                    return;
                }
                if (UpdateChecker.isNewer(fTag, current)) {
                    String text = "發現新版本 " + fTag + "（目前 " + current + "）";
                    if (updateStatus != null) updateStatus.setText(text);
                    AlertDialog.Builder builder = new AlertDialog.Builder(this)
                            .setTitle("檢查更新")
                            .setMessage(text)
                            .setNegativeButton("稍後", null);
                    if (fDownloadUrl != null && !fDownloadUrl.isEmpty()) {
                        builder.setPositiveButton("前往下載", (dialog, which) -> {
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW,
                                        Uri.parse(fDownloadUrl)));
                            } catch (Throwable t) {
                                toast("無法開啟下載連結");
                            }
                        });
                    }
                    builder.show();
                } else {
                    String text = "已是最新版本（目前 " + current
                            + "，GitHub 最新 " + fTag + "）";
                    if (updateStatus != null) updateStatus.setText(text);
                    new AlertDialog.Builder(this)
                            .setTitle("檢查更新")
                            .setMessage(text)
                            .setPositiveButton("知道了", null)
                            .show();
                }
            });
        }, "sana-update-check").start();
    }

    @Override
    public void onStateChanged() {
        refresh();
    }
}
