package uk.ciyun.sanasolver;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 珍寶試算共用狀態：主畫面分頁與懸浮窗分頁共用同一份輸入/結果，
 * 持久化到 SharedPreferences（與 AppState 同一份 sana_solver）。
 * 本機歷史最近 20 筆，只存裝置、不上傳。
 */
public final class LuckState {

    public interface Listener {
        void onLuckChanged();
    }

    public static final int TAB_SOLVER = 0;
    public static final int TAB_LUCK = 1;

    // 欄位索引（主畫面 EditText 與懸浮窗鍵盤共用）
    public static final int F_N = 0, F_S = 1, F_A = 2, F_TS = 3, F_US = 4, F_TA = 5, F_UA = 6;
    public static final int FIELD_COUNT = 7;
    private static final String[] FIELD_KEYS = {
            "luck_n", "luck_s", "luck_a", "luck_ts", "luck_us", "luck_ta", "luck_ua"};

    private static final String PREFS = "sana_solver";
    private static final int HISTORY_MAX = 20;

    public int tab = TAB_SOLVER;
    public String pool = "general";
    // 初始池別 general，總件數預設取 LuckCalculator.defaultTotals("general") = 1/2
    private final String[] fields = {"", "", "",
            String.valueOf(LuckCalculator.defaultTotals("general")[0]), "",
            String.valueOf(LuckCalculator.defaultTotals("general")[1]), ""};
    /** 總件數預設遷移（舊預設 1/4 → 各池正確預設）已執行旗標，只跑一次。 */
    private boolean defaultsV2 = false;
    public boolean nr = false, cs = false, ca = false;

    public static final class HistoryEntry {
        public final long time;
        public final String pool;
        public final int n, s, a, score;

        HistoryEntry(long time, String pool, int n, int s, int a, int score) {
            this.time = time;
            this.pool = pool;
            this.n = n; this.s = s; this.a = a; this.score = score;
        }

        public String display() {
            String when = new SimpleDateFormat("MM/dd HH:mm", Locale.TAIWAN)
                    .format(new Date(time));
            return when + " " + LuckCalculator.poolName(pool)
                    + " " + n + "抽 稀世" + s + " 奇珍" + a
                    + " → " + score + "分 " + LuckCalculator.labelFor(score);
        }
    }

    public final List<HistoryEntry> history = new ArrayList<>();

    private final List<Listener> listeners = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Context appContext;

    private static final LuckState INSTANCE = new LuckState();

    public static LuckState get() {
        return INSTANCE;
    }

    private LuckState() {}

    public synchronized void init(Context ctx) {
        if (appContext != null) return;
        appContext = ctx.getApplicationContext();
        SharedPreferences p = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        tab = p.getInt("ui_tab", TAB_SOLVER);
        pool = p.getString("luck_pool", "general");
        if (pool == null) pool = "general";
        for (int i = 0; i < FIELD_COUNT; i++) {
            String v = p.getString(FIELD_KEYS[i], fields[i]);
            fields[i] = v == null ? "" : v;
        }
        nr = p.getBoolean("luck_nr", false);
        cs = p.getBoolean("luck_cs", false);
        ca = p.getBoolean("luck_ca", false);
        history.clear();
        String saved = p.getString("luck_history", "");
        if (saved != null && !saved.isEmpty()) {
            for (String part : saved.split(";")) {
                String[] cols = part.split(",");
                if (cols.length != 6) continue;
                try {
                    history.add(new HistoryEntry(
                            Long.parseLong(cols[0]), cols[1],
                            Integer.parseInt(cols[2]), Integer.parseInt(cols[3]),
                            Integer.parseInt(cols[4]), Integer.parseInt(cols[5])));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        // 一次性遷移：舊版除舊賽季外總件數一律預設 1/4，正確預設為
        // 一般/聯動/傑克 1/2、深淵 1/4。目前池別屬前三者且存值仍是舊預設
        // 1/4 時改成 1/2；深淵 1/4、舊賽季 45/210 與使用者自訂值不動。
        // 旗標無論是否改值都寫入，之後手動改回 1/4 不會再被覆蓋。
        defaultsV2 = p.getBoolean("luck_defaults_v2", false);
        if (!defaultsV2) {
            defaultsV2 = true;
            if (("general".equals(pool) || "collab".equals(pool) || "jack".equals(pool))
                    && "1".equals(fields[F_TS]) && "4".equals(fields[F_TA])) {
                int[] totals = LuckCalculator.defaultTotals(pool);
                fields[F_TS] = String.valueOf(totals[0]);
                fields[F_TA] = String.valueOf(totals[1]);
            }
            save();
        }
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
            for (Listener l : copy) l.onLuckChanged();
        });
    }

    private synchronized void save() {
        if (appContext == null) return;
        SharedPreferences.Editor e =
                appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putInt("ui_tab", tab).putString("luck_pool", pool);
        for (int i = 0; i < FIELD_COUNT; i++) e.putString(FIELD_KEYS[i], fields[i]);
        e.putBoolean("luck_nr", nr).putBoolean("luck_cs", cs).putBoolean("luck_ca", ca);
        e.putBoolean("luck_defaults_v2", defaultsV2);
        StringBuilder sb = new StringBuilder();
        for (HistoryEntry h : history) {
            if (sb.length() > 0) sb.append(';');
            sb.append(h.time).append(',').append(h.pool).append(',')
                    .append(h.n).append(',').append(h.s).append(',')
                    .append(h.a).append(',').append(h.score);
        }
        e.putString("luck_history", sb.toString());
        e.apply();
    }

    public synchronized String field(int index) {
        return fields[index];
    }

    public synchronized void setTab(int newTab) {
        if (tab == newTab) return;
        tab = newTab;
        save();
        notifyListeners();
    }

    /**
     * 切換池別：總件數回到該池預設（LuckCalculator.defaultTotals：
     * 一般/聯動/傑克 1/2、深淵 1/4、舊賽季鎖 45/210），
     * 抽數/稀世/奇珍與不重複手動值保留（保證池顯示自動推導，切回來還在）。
     */
    public synchronized void setPool(String newPool) {
        if (newPool == null || newPool.equals(pool)) return;
        pool = newPool;
        applyPoolTotalDefaults();
        save();
        notifyListeners();
    }

    private void applyPoolTotalDefaults() {
        int[] totals = LuckCalculator.defaultTotals(pool);
        fields[F_TS] = String.valueOf(totals[0]);
        fields[F_TA] = String.valueOf(totals[1]);
    }

    public synchronized void setField(int index, String value) {
        String v = value == null ? "" : value.trim();
        if (fields[index].equals(v)) return;
        fields[index] = v;
        save();
        notifyListeners();
    }

    public synchronized void setNr(boolean v) {
        if (nr == v) return;
        nr = v;
        save();
        notifyListeners();
    }

    public synchronized void setCs(boolean v) {
        if (cs == v) return;
        cs = v;
        save();
        notifyListeners();
    }

    public synchronized void setCa(boolean v) {
        if (ca == v) return;
        ca = v;
        save();
        notifyListeners();
    }

    /** 清空輸入（保留目前池別），總件數回預設、開關全關。 */
    public synchronized void clearInputs() {
        fields[F_N] = "";
        fields[F_S] = "";
        fields[F_A] = "";
        fields[F_US] = "";
        fields[F_UA] = "";
        applyPoolTotalDefaults();
        nr = false;
        cs = false;
        ca = false;
        save();
        notifyListeners();
    }

    /**
     * OCR 待確認套用：池別有判斷出來才切換（總件數回該池預設），
     * n 必有值，s/a 沒讀到留空讓使用者補；不重複與開關重置。
     */
    public synchronized void applyOcr(String ocrPool, Integer n, Integer s, Integer a) {
        if (ocrPool != null) pool = ocrPool;
        applyPoolTotalDefaults();
        // 只填有讀到的欄位；缺欄保留原輸入，由使用者手動補（待確認區會標出缺欄）
        if (n != null) fields[F_N] = String.valueOf(n);
        if (s != null) fields[F_S] = String.valueOf(s);
        if (a != null) fields[F_A] = String.valueOf(a);
        fields[F_US] = "";
        fields[F_UA] = "";
        nr = false;
        cs = false;
        ca = false;
        save();
        notifyListeners();
    }

    private static Integer parseOrNull(String v) {
        if (v == null || v.trim().isEmpty()) return null;
        try {
            long parsed = Long.parseLong(v.trim());
            if (parsed > 9999999) parsed = 9999999;
            if (parsed < -9999999) parsed = -9999999;
            return (int) parsed;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int parseOrZero(String v) {
        Integer parsed = parseOrNull(v);
        return parsed == null ? 0 : parsed;
    }

    public synchronized LuckCalculator.Input input() {
        LuckCalculator.Input in = new LuckCalculator.Input();
        in.pool = pool;
        in.n = parseOrZero(fields[F_N]);
        in.s = parseOrZero(fields[F_S]);
        in.a = parseOrZero(fields[F_A]);
        in.ts = parseOrNull(fields[F_TS]);
        in.us = parseOrNull(fields[F_US]);
        in.ta = parseOrNull(fields[F_TA]);
        in.ua = parseOrNull(fields[F_UA]);
        in.nr = nr;
        in.cs = cs;
        in.ca = ca;
        return in;
    }

    public LuckCalculator.Result result() {
        return LuckCalculator.evaluate(input());
    }

    /** 保存目前結果到本機歷史（最新在前，最多 20 筆）；無分數回 false。 */
    public synchronized boolean saveRecord() {
        LuckCalculator.Input in = input();
        LuckCalculator.Result r = LuckCalculator.evaluate(in);
        if (r.invalid || !r.hasScore) return false;
        history.add(0, new HistoryEntry(
                System.currentTimeMillis(), in.pool, in.n, in.s, in.a, r.score));
        while (history.size() > HISTORY_MAX) history.remove(history.size() - 1);
        save();
        notifyListeners();
        return true;
    }

    public synchronized void clearHistory() {
        if (history.isEmpty()) return;
        history.clear();
        save();
        notifyListeners();
    }
}
