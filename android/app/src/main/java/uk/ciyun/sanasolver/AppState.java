package uk.ciyun.sanasolver;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 全 App 共用狀態：設定、歷史紀錄、解題結果；主畫面與懸浮窗共用。 */
public final class AppState {

    public interface Listener {
        void onStateChanged();
    }

    private static final String PREFS = "sana_solver";

    public int digits = 3;
    public boolean allowRepeat = false;
    public boolean allowLeadingZero = true;
    public final List<Solver.Record> history = new ArrayList<>();
    public Solver.Result result = null;
    public boolean computing = false;

    private final List<Listener> listeners = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Context appContext;

    private static final AppState INSTANCE = new AppState();

    public static AppState get() {
        return INSTANCE;
    }

    private AppState() {}

    public synchronized void init(Context ctx) {
        if (appContext != null) return;
        appContext = ctx.getApplicationContext();
        SharedPreferences p = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        digits = p.getInt("digits", 3);
        allowRepeat = p.getBoolean("allowRepeat", false);
        allowLeadingZero = p.getBoolean("allowLeadingZero", true);
        String saved = p.getString("history", "");
        history.clear();
        if (saved != null && !saved.isEmpty()) {
            for (String part : saved.split(",")) {
                Solver.Record r = Solver.Record.parse(part);
                if (r != null && r.guess.length() == digits) history.add(r);
            }
        }
        recompute();
    }

    public synchronized void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public synchronized void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void notifyListeners() {
        List<Listener> copy;
        synchronized (this) {
            copy = new ArrayList<>(listeners);
        }
        main.post(() -> {
            for (Listener l : copy) l.onStateChanged();
        });
    }

    private synchronized void save() {
        if (appContext == null) return;
        StringBuilder sb = new StringBuilder();
        for (Solver.Record r : history) {
            if (sb.length() > 0) sb.append(',');
            sb.append(r.serialize());
        }
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("digits", digits)
                .putBoolean("allowRepeat", allowRepeat)
                .putBoolean("allowLeadingZero", allowLeadingZero)
                .putString("history", sb.toString())
                .apply();
    }

    /**
     * 設定變更（主畫面與懸浮窗共用同一份狀態並持久化）。
     * 位數或可否重複改變時清空全部舊紀錄；首位 0 改為不可時，
     * 只移除首位為 0 的紀錄。回傳被清掉的筆數，供 UI 提示。
     */
    public synchronized int setSettings(int newDigits, boolean repeat, boolean leadingZero) {
        boolean ruleChanged = newDigits != digits || repeat != allowRepeat;
        boolean leadingZeroChanged = leadingZero != allowLeadingZero;
        if (!ruleChanged && !leadingZeroChanged) return 0;
        int before = history.size();
        digits = newDigits;
        allowRepeat = repeat;
        allowLeadingZero = leadingZero;
        if (ruleChanged) {
            history.clear();
        } else if (!allowLeadingZero) {
            history.removeIf(r -> r.guess.startsWith("0"));
        }
        result = null;
        save();
        recompute();
        return before - history.size();
    }

    public synchronized boolean addRecord(Solver.Record r) {
        if (r.guess.length() != digits) return false;
        for (Solver.Record e : history) {
            if (e.guess.equals(r.guess) && e.a == r.a && e.b == r.b) return false;
        }
        history.add(r);
        save();
        recompute();
        return true;
    }

    public synchronized int addRecords(List<Solver.Record> records) {
        int added = 0;
        for (Solver.Record r : records) {
            if (r.guess.length() != digits) continue;
            boolean dup = false;
            for (Solver.Record e : history) {
                if (e.guess.equals(r.guess) && e.a == r.a && e.b == r.b) { dup = true; break; }
            }
            if (!dup) {
                history.add(r);
                added++;
            }
        }
        if (added > 0) {
            save();
            recompute();
        }
        return added;
    }

    public synchronized void removeRecord(int index) {
        if (index < 0 || index >= history.size()) return;
        history.remove(index);
        save();
        recompute();
    }

    public synchronized void clearHistory() {
        history.clear();
        save();
        recompute();
    }

    /** 背景計算候選與建議，完成後通知 UI。 */
    public void recompute() {
        final int d;
        final boolean rep;
        final boolean lz;
        final List<Solver.Record> hist;
        synchronized (this) {
            d = digits;
            rep = allowRepeat;
            lz = allowLeadingZero;
            hist = new ArrayList<>(history);
            computing = true;
        }
        notifyListeners();
        executor.execute(() -> {
            Solver.Result r = Solver.solve(d, rep, lz, hist);
            synchronized (AppState.this) {
                // 計算期間設定又變了就丟棄舊結果（新計算已排入佇列）
                if (d == digits && rep == allowRepeat && lz == allowLeadingZero
                        && hist.size() == history.size()) {
                    result = r;
                    computing = false;
                }
            }
            notifyListeners();
        });
    }

    public String resultSummary() {
        if (computing && result == null) return "計算中…";
        if (result == null) return "尚未計算";
        if (result.candidateCount == 0) return "候選 0：紀錄互相矛盾，請檢查輸入";
        if (result.candidateCount == 1) return "答案就是 " + result.suggestion + " 🎉";
        return "候選 " + result.candidateCount + " 個，建議猜 " + result.suggestion;
    }
}
