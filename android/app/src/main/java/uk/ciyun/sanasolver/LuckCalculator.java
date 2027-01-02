package uk.ciyun.sanasolver;

/**
 * 精華歐非試算（單池）純邏輯，精確移植自網頁版
 * ~/workspace/discord-bot/src/06-idv-luck.js 的 poolScoreSplit 與 helpers
 * （phi、midRank、stepA、stepS、distItemsSide、distDrawsSide、distDrawsAbyssA），
 * 以及客戶端 entryVals 的 q 建構與 invalid 判定（rs/ra 重複次數欄位不在 App 範圍）。
 * 不要自行改公式；改公式先改網頁版，再同步這裡並重跑 parity 測試。
 *
 * 總分＝稀有度40%＋不重複效率30%＋收集進度30%，各部分先四捨五入再加權；
 * 不重複留空（或總件數兩邊留空）只算稀有度；保證不重複型效率中性 50。
 */
public final class LuckCalculator {

    public static final String[] POOL_IDS = {"general", "memory", "abyss", "collab", "jack"};
    public static final String[] POOL_NAMES = {
            "一般賽季精華", "記憶珍寶・舊賽季", "深淵珍寶", "聯動精華", "傑克精華"};

    /** 舊賽季總件數固定值（2026-12-31 圖鑑實數），鎖定不可改，換季由站方更新。 */
    public static final int MEMORY_TS = 45;
    public static final int MEMORY_TA = 210;

    private LuckCalculator() {}

    public static int poolIndex(String pool) {
        for (int i = 0; i < POOL_IDS.length; i++) {
            if (POOL_IDS[i].equals(pool)) return i;
        }
        return 0;
    }

    public static String poolName(String pool) {
        return POOL_NAMES[poolIndex(pool)];
    }

    /**
     * 各池總件數預設 {稀世總件數 ts, 奇珍總件數 ta}（庫咪 2027-01-02 糾正）：
     * 一般／聯動／傑克 1/2（傑克池只有金紋大觸是金皮，綠紋/白紋大觸是紫皮）、
     * 深淵 1/4、記憶珍寶・舊賽季 45/210 鎖定。未知池別比照 poolIndex 回 general。
     */
    public static int[] defaultTotals(String pool) {
        if ("memory".equals(pool)) return new int[]{MEMORY_TS, MEMORY_TA};
        if ("abyss".equals(pool)) return new int[]{1, 4};
        return new int[]{1, 2};
    }

    /** 深淵／記憶珍寶固定保證不重複。 */
    public static boolean isFixedGuaranteed(String pool) {
        return "abyss".equals(pool) || "memory".equals(pool);
    }

    public static String labelFor(int score) {
        if (score >= 80) return "歐皇";
        if (score >= 65) return "偏歐";
        if (score >= 45) return "普通";
        if (score >= 30) return "偏非";
        return "非酋";
    }

    public static final class Input {
        public String pool = "general";
        public int n, s, a;
        /** null = 留空。memory 的 ts/ta 會被強制為 45/210。 */
        public Integer ts, us, ta, ua;
        public boolean nr, cs, ca;

        public Input() {}

        public Input(String pool, int n, int s, int a,
                     Integer ts, Integer us, Integer ta, Integer ua,
                     boolean nr, boolean cs, boolean ca) {
            this.pool = pool;
            this.n = n; this.s = s; this.a = a;
            this.ts = ts; this.us = us; this.ta = ta; this.ua = ua;
            this.nr = nr; this.cs = cs; this.ca = ca;
        }
    }

    public static final class Result {
        public boolean invalid = false;
        public String error = null;
        /** n=0 且數字合法時為 false（尚未輸入抽數，不給分也不警告）。 */
        public boolean hasScore = false;
        public int score, rarity;
        /** null = 只算稀有度（舊公式／總件數留空／已收集完畢該邊不計）。 */
        public Integer eff, coll;
        public boolean guaranteed = false;
        /** 保證型／已收集完畢時自動推導的不重複件數（UI 唯讀顯示用），其餘 null。 */
        public Integer derivedUs, derivedUa;

        public boolean rarityOnly() {
            return hasScore && eff == null;
        }

        public String label() {
            return labelFor(score);
        }
    }

    private static double rateS(String pool) {
        return "general".equals(pool) ? 0.007 : 0.005;
    }

    private static final double RATE_A = 0.025;

    public static Result evaluate(Input in) {
        Result r = new Result();
        String pool = in.pool == null ? "general" : in.pool;
        boolean memory = "memory".equals(pool);
        boolean guaranteed = isFixedGuaranteed(pool) || in.nr;
        r.guaranteed = guaranteed;
        int n = in.n, s = in.s, a = in.a;
        boolean cs = in.cs, ca = in.ca;

        // ---- entryVals 的 q 建構（與網頁版一致）----
        Integer qTs, qUs, qTa, qUa;
        boolean hasQ;
        if (guaranteed) {
            // 注意：不可寫 memory ? MEMORY_TS : in.ts，三元運算子會拆箱 in.ts 造成 NPE
            Integer tsV = memory ? Integer.valueOf(MEMORY_TS) : in.ts;
            Integer taV = memory ? Integer.valueOf(MEMORY_TA) : in.ta;
            boolean sSide = tsV != null && (tsV > 1 || cs);
            qTs = sSide ? tsV : null;
            qUs = sSide ? (cs ? tsV : Math.min(s, tsV)) : null;
            qTa = taV;
            qUa = taV == null ? null : (ca ? taV : Math.min(a, taV));
            hasQ = true;
            // UI 唯讀顯示的自動推導值（比照網頁版 syncEntryUi/calc 填回欄位）
            r.derivedUs = tsV == null ? null : (cs ? tsV : Math.min(s, tsV));
            r.derivedUa = taV == null ? null : (ca ? taV : Math.min(a, taV));
        } else {
            boolean hasUs = in.ts != null && (cs || in.us != null);
            boolean hasUa = in.ta != null && (ca || in.ua != null);
            hasQ = hasUs || hasUa || cs || ca;
            qTs = hasUs ? in.ts : null;
            qUs = hasUs ? (cs ? in.ts : in.us) : null;
            qTa = hasUa ? in.ta : null;
            qUa = hasUa ? (ca ? in.ta : in.ua) : null;
            if (cs) r.derivedUs = in.ts;
            if (ca) r.derivedUa = in.ta;
        }

        // ---- invalid 判定（與網頁版 entryVals 一致，訊息依原因細分）----
        String error = null;
        boolean bad = n < 0 || s < 0 || a < 0
                || (!memory && ((in.ts != null && in.ts < 0) || (in.ta != null && in.ta < 0)))
                || (!guaranteed && ((in.us != null && in.us < 0) || (in.ua != null && in.ua < 0)));
        if (bad) error = "數字不能是負數";
        boolean badU;
        if (guaranteed) {
            badU = !memory && ((in.ts != null && in.ts > 1000) || (in.ta != null && in.ta > 1000));
            if (badU && error == null) error = "總件數不能超過 1000（不知道就留空）";
        } else {
            boolean totalsTooBig = (in.ts != null && in.ts > 1000)
                    || (in.ta != null && in.ta > 1000);
            boolean sBad = !cs && sideBad(qUs != null, in.ts, qUs == null ? 0 : qUs, s);
            boolean aBad = !ca && sideBad(qUa != null, in.ta, qUa == null ? 0 : qUa, a);
            badU = totalsTooBig || sBad || aBad;
            if (error == null && totalsTooBig) error = "總件數不能超過 1000（不知道就留空）";
            else if (error == null && sBad)
                error = "稀世不重複不能超過總件數與抽中件數的較小者，抽中有件數時不重複至少 1";
            else if (error == null && aBad)
                error = "奇珍不重複不能超過總件數與抽中件數的較小者，抽中有件數時不重複至少 1";
        }
        if (error == null && n > 1000000) error = "抽數上限 1,000,000";
        if (error == null && (s > n || a > n || s + a > n))
            error = "稀世＋奇珍不能超過抽數";
        if (error == null && n == 0 && (s > 0 || a > 0
                || (hasQ && ((!cs && qUs != null && qUs > 0)
                || (!ca && qUa != null && qUa > 0)))))
            error = "抽數要大於 0";
        if (bad || badU || n > 1000000 || s > n || a > n || s + a > n
                || (n == 0 && (s > 0 || a > 0
                || (hasQ && ((!cs && qUs != null && qUs > 0)
                || (!ca && qUa != null && qUa > 0)))))) {
            r.invalid = true;
            r.error = error != null ? error : "請檢查數字";
            return r;
        }
        if (n == 0) return r; // 尚未輸入，不給分

        double ps = rateS(pool), pa = RATE_A;
        double z = 0.7 * (s - n * ps) / Math.sqrt(n * ps * (1 - ps))
                + 0.3 * (a - n * pa) / Math.sqrt(n * pa * (1 - pa));
        int rarity = (int) Math.round(100 * phi(z));
        r.rarity = rarity;
        r.hasScore = true;
        if (!hasQ) {
            r.score = rarity;
            return r;
        }
        // ---- poolScoreSplit ----
        double effW = 0, effSum = 0, collW = 0, collSum = 0;
        // 稀世邊
        if (qTs != null && qTs > 0 && (cs || qUs != null) && !cs) {
            if (s > 0 && !guaranteed) {
                effSum += s * midRank(distItemsSide(s, qTs, false), qUs);
                effW += s;
            }
            collSum += qTs * midRank(guaranteed
                    ? distDrawsAbyssA(n, qTs, ps)
                    : distDrawsSide(n, qTs, ps, false), qUs);
            collW += qTs;
        }
        // 奇珍邊
        if (qTa != null && qTa > 0 && (ca || qUa != null) && !ca) {
            if (a > 0 && !guaranteed) {
                effSum += a * midRank(distItemsSide(a, qTa, true), qUa);
                effW += a;
            }
            collSum += qTa * midRank(guaranteed
                    ? distDrawsAbyssA(n, qTa, pa)
                    : distDrawsSide(n, qTa, pa, true), qUa);
            collW += qTa;
        }
        if (collW == 0) {
            r.score = rarity;
            return r;
        }
        int eff = effW > 0 ? (int) Math.round(effSum / effW) : 50;
        int coll = (int) Math.round(collSum / collW);
        r.eff = eff;
        r.coll = coll;
        r.score = (int) Math.round(0.4 * rarity + 0.3 * eff + 0.3 * coll);
        return r;
    }

    private static boolean sideBad(boolean has, Integer tot, int u, int items) {
        return has && tot != null
                && (tot > 1000 || u > Math.min(tot, items) || (items > 0 && u < 1));
    }

    // ---- 以下 helpers 與 JS 版逐行對應 ----

    private static double phi(double z) {
        double t = 1 / (1 + 0.2316419 * Math.abs(z));
        double d = Math.exp(-z * z / 2) / Math.sqrt(2 * Math.PI);
        double q = d * t * (0.31938153 + t * (-0.356563782 + t * (1.781477937
                + t * (-1.821255978 + t * 1.330274429))));
        return z >= 0 ? 1 - q : q;
    }

    private static double midRank(double[] dist, int u) {
        double below = 0;
        for (int i = 0; i < u && i < dist.length; i++) below += dist[i];
        double at = (u >= 0 && u < dist.length) ? dist[u] : 0;
        return 100 * (below + 0.5 * at);
    }

    /** 一件奇珍的狀態轉移，w=此事件機率權重；run=連續相同奇珍次數。 */
    private static double[][] stepA(double[][] dp, int T, double w) {
        double[][] nd = new double[T + 1][3];
        for (int u = 0; u <= T; u++) {
            for (int run = 0; run < 3; run++) {
                double pr = dp[u][run] * w;
                if (pr == 0) continue;
                if (run >= 2 && T > 1) { // 保底：下一次奇珍必為其他奇珍
                    if (u < T) nd[u + 1][1] += pr * (T - u) / (T - 1);
                    if (u >= 1) nd[u][1] += pr * (u - 1) / (T - 1);
                } else if (T == 1) {
                    nd[1][2] += pr;
                } else {
                    if (u < T) nd[u + 1][1] += pr * (T - u) / T;
                    if (run == 0) nd[u][1] += pr * u / T;
                    else if (run == 1) { nd[u][2] += pr / T; nd[u][1] += pr * (u - 1) / T; }
                    else { nd[u][2] += pr / T; nd[u][1] += pr * (u - 1) / T; }
                }
            }
        }
        return nd;
    }

    /** 一件稀世（不影響奇珍連續狀態）。 */
    private static double[][] stepS(double[][] dp, int T, double w) {
        double[][] nd = new double[T + 1][3];
        for (int u = 0; u <= T; u++) {
            for (int run = 0; run < 3; run++) {
                double pr = dp[u][run] * w;
                if (pr == 0) continue;
                if (u < T) nd[u + 1][run] += pr * (T - u) / T;
                nd[u][run] += pr * u / T;
            }
        }
        return nd;
    }

    private static double[] distOf(double[][] dp) {
        double[] dist = new double[dp.length];
        for (int i = 0; i < dp.length; i++) dist[i] = dp[i][0] + dp[i][1] + dp[i][2];
        return dist;
    }

    private static double tailOf(double[][] dp, int T) {
        return 1 - (dp[T][0] + dp[T][1] + dp[T][2]);
    }

    /** 已抽中 items 件該稀有度時，不重複件數的分佈（不重複效率用）。 */
    private static double[] distItemsSide(int items, int T, boolean isA) {
        double[][] dp = new double[T + 1][3];
        dp[0][0] = 1;
        for (int i = 0; i < items && i < 10000 && tailOf(dp, T) > 1e-12; i++) {
            dp = isA ? stepA(dp, T, 1) : stepS(dp, T, 1);
        }
        return distOf(dp);
    }

    /** 抽 n 次後該稀有度不重複件數的分佈（收集進度用）；大 n×T 改常態近似。 */
    private static double[] distDrawsSide(int n, int T, double prob, boolean isA) {
        if ((long) n * T > 200000) {
            double pe = prob / T;
            double q = 1 - Math.pow(1 - pe, n);
            double mean = T * q;
            double cov = Math.pow(1 - 2 * pe, n) - Math.pow(1 - pe, 2.0 * n);
            double sd = Math.sqrt(Math.max(1e-9, T * q * (1 - q) + (double) T * (T - 1) * cov));
            double[] dist = new double[T + 1];
            for (int u = 0; u <= T; u++) {
                dist[u] = Math.max(0, phi((u + 0.5 - mean) / sd) - phi((u - 0.5 - mean) / sd));
            }
            return dist;
        }
        double[][] dp = new double[T + 1][3];
        dp[0][0] = 1;
        for (int i = 0; i < n && tailOf(dp, T) > 1e-10; i++) {
            double[][] hit = isA ? stepA(dp, T, prob) : stepS(dp, T, prob);
            double[][] nd = new double[T + 1][3];
            for (int u = 0; u <= T; u++) {
                for (int run = 0; run < 3; run++) {
                    nd[u][run] = dp[u][run] * (1 - prob) + hit[u][run];
                }
            }
            dp = nd;
        }
        return distOf(dp);
    }

    /**
     * 保證不重複型收集分佈：集齊前保證不重複、集齊後才隨機重複，
     * U=min(出貨數, 總件數)；出貨數二項近似。
     */
    private static double[] distDrawsAbyssA(int n, int T, double pa) {
        if ((long) n * T > 200000) {
            double mean = n * pa;
            double sd = Math.sqrt(Math.max(1e-9, n * pa * (1 - pa)));
            double[] dist = new double[T + 1];
            for (int u = 0; u < T; u++) {
                dist[u] = Math.max(0, phi((u + 0.5 - mean) / sd) - phi((u - 0.5 - mean) / sd));
            }
            dist[T] = Math.max(0, 1 - phi((T - 0.5 - mean) / sd));
            return dist;
        }
        double[] dp = new double[T + 1];
        dp[0] = 1;
        for (int i = 0; i < n; i++) {
            double[] nd = new double[T + 1];
            for (int u = 0; u <= T; u++) {
                if (dp[u] == 0) continue;
                nd[u] += dp[u] * (1 - pa);
                nd[Math.min(u + 1, T)] += dp[u] * pa;
            }
            dp = nd;
        }
        return dp;
    }
}
