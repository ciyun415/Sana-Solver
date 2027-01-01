package uk.ciyun.sanasolver;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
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

/** 主畫面：權限引導、題目設定、手動輸入紀錄、解題結果。 */
public class MainActivity extends Activity implements AppState.Listener, CaptureService.StateListener {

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

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppState.get().init(this);
        buildUi();
        AppState.get().addListener(this);
        CaptureService.addStateListener(this);
        refresh();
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
        AppState.get().removeListener(this);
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
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        scroll.addView(root);

        root.addView(label("紗奈解題助手 ☁️", 24, true));
        root.addView(label("1A2B 解題器：設定題目、輸入歷史紀錄，幫你算候選與建議下一猜。"
                + "開啟懸浮窗後可在遊戲畫面上截圖識別紀錄。", 14, false));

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

        // 題目設定
        root.addView(label("題目設定", 18, true));
        LinearLayout digitsRow = new LinearLayout(this);
        digitsRow.setOrientation(LinearLayout.HORIZONTAL);
        digitsRow.setGravity(Gravity.CENTER_VERTICAL);
        digitsRow.addView(label("數字位數：", 15, false));
        digitsSpinner = new Spinner(this);
        digitsSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"3 位", "4 位", "5 位", "6 位"}));
        digitsRow.addView(digitsSpinner);
        root.addView(digitsRow);

        repeatSwitch = new Switch(this);
        repeatSwitch.setText("數字可重複");
        repeatSwitch.setTextSize(15);
        root.addView(repeatSwitch);

        leadingZeroSwitch = new Switch(this);
        leadingZeroSwitch.setText("首位可為 0");
        leadingZeroSwitch.setTextSize(15);
        root.addView(leadingZeroSwitch);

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
        root.addView(label("解題結果", 18, true));
        resultText = label("", 17, true);
        resultText.setTextColor(0xFF5B4BC4);
        root.addView(resultText);

        // 手動新增紀錄
        root.addView(label("手動新增歷史紀錄", 18, true));
        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        guessInput = numberInput("猜測");
        aInput = numberInput("A");
        bInput = numberInput("B");
        addRow.addView(guessInput, new LinearLayout.LayoutParams(dp(110), dp(52)));
        addRow.addView(aInput, new LinearLayout.LayoutParams(dp(60), dp(52)));
        addRow.addView(bInput, new LinearLayout.LayoutParams(dp(60), dp(52)));
        Button addBtn = new Button(this);
        addBtn.setText("新增");
        addBtn.setAllCaps(false);
        addBtn.setOnClickListener(v -> manualAdd());
        addRow.addView(addBtn);
        root.addView(addRow);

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
        historyTitleRow.addView(clearBtn);
        root.addView(historyTitleRow);

        historyContainer = new LinearLayout(this);
        historyContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(historyContainer);

        setContentView(scroll);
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
            row.addView(del);
            historyContainer.addView(row);
        }
        refreshPermissionCards();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onStateChanged() {
        refresh();
    }
}
