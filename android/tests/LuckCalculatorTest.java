import uk.ciyun.sanasolver.LuckCalculator;

/**
 * LuckCalculator 公式 parity 測試：預期值由網頁版 JS 公式
 * （~/workspace/discord-bot/src/06-idv-luck.js 的 poolScoreSplit + entryVals 轉寫）
 * 以 node 產生，Java 移植必須逐組一致（分數與拆解）。
 * 重跑：見 README「測試」段落的 javac/java 指令。
 */
public class LuckCalculatorTest {

    private static int passed = 0;

    private static void check(String pool, int n, int s, int a,
                              Integer ts, Integer us, Integer ta, Integer ua,
                              boolean nr, boolean cs, boolean ca,
                              boolean expInvalid, Integer expScore, Integer expRarity,
                              Integer expEff, Integer expColl) {
        LuckCalculator.Input in = new LuckCalculator.Input(
                pool, n, s, a, ts, us, ta, ua, nr, cs, ca);
        LuckCalculator.Result r = LuckCalculator.evaluate(in);
        String desc = pool + " n=" + n + " s=" + s + " a=" + a
                + " ts=" + ts + " us=" + us + " ta=" + ta + " ua=" + ua
                + " nr=" + nr + " cs=" + cs + " ca=" + ca;
        if (r.invalid != expInvalid) {
            throw new AssertionError(desc + " invalid 預期 " + expInvalid
                    + " 實際 " + r.invalid + " (" + r.error + ")");
        }
        if (!expInvalid) {
            Integer score = r.hasScore ? r.score : null;
            Integer rarity = r.hasScore ? r.rarity : null;
            if (!eq(score, expScore) || !eq(rarity, expRarity)
                    || !eq(r.eff, expEff) || !eq(r.coll, expColl)) {
                throw new AssertionError(desc + " 預期 score=" + expScore
                        + " rarity=" + expRarity + " eff=" + expEff + " coll=" + expColl
                        + " 實際 score=" + score + " rarity=" + rarity
                        + " eff=" + r.eff + " coll=" + r.coll);
            }
        }
        passed++;
        System.out.println("OK " + desc + " -> "
                + (r.invalid ? "invalid" : (r.hasScore ? r.score + "分" : "無分數")));
    }

    private static boolean eq(Integer x, Integer y) {
        return x == null ? y == null : x.equals(y);
    }

    public static void main(String[] args) {
        // 庫咪實測案例：深淵 59 抽、稀世 0、奇珍 2 = 52 分（第一組）
        check("abyss", 59, 0, 2, 1, null, 4, null, false, false, false, false, 52, 40, 50, 69);
        check("abyss", 113, 0, 4, 1, null, 4, null, false, false, false, false, 55, 38, 50, 84);
        check("general", 59, 0, 2, 1, 0, 4, 2, false, false, false, false, 54, 37, 63, 68);
        check("general", 59, 0, 2, 1, null, 4, 2, false, false, false, false, 57, 37, 63, 77);
        check("general", 200, 1, 5, 1, 1, 4, 4, false, false, false, false, 65, 41, 81, 81);
        check("general", 200, 1, 5, 1, null, 4, null, false, false, false, false, 41, 41, null, null);
        check("general", 100, 0, 3, null, null, null, null, false, false, false, false, 31, 31, null, null);
        check("general", 150, 1, 4, 1, null, 4, null, true, false, false, false, 57, 50, 50, 74);
        check("general", 150, 1, 4, null, null, null, null, true, false, false, false, 50, 50, null, null);
        check("memory", 2070, 12, 50, 45, null, 210, null, false, false, false, false, 53, 61, 50, 46);
        check("memory", 500, 2, 13, 45, null, 210, null, false, false, false, false, 49, 43, 50, 55);
        check("memory", 100, 0, 2, 45, null, 210, null, false, false, true, false, 35, 28, 50, 30);
        check("collab", 180, 0, 5, 1, 0, 4, 3, false, false, false, false, 39, 28, 43, 49);
        check("collab", 180, 1, 5, 2, null, 6, null, true, false, false, false, 56, 56, 50, 61);
        check("jack", 250, 1, 6, 1, 1, 4, 4, false, false, false, false, 63, 43, 75, 76);
        check("general", 80, 1, 2, 1, null, 4, null, false, true, true, false, 66, 66, null, null);
        check("memory", 300, 3, 8, 45, null, 210, null, false, true, true, false, 82, 82, null, null);
        check("collab", 90, 0, 3, 1, null, 4, null, true, false, true, false, 37, 37, null, null);
        check("jack", 60, 0, 1, 1, null, 4, 1, false, true, false, false, 40, 31, 50, 42);
        check("general", 80, 1, 2, 1, 1, 4, null, false, false, true, false, 65, 66, 50, 79);
        check("general", 30, 1, 2, 1, 1, 4, 2, false, false, false, false, 83, 95, 58, 92);
        check("general", 300, 0, 4, 1, 0, 4, 2, false, false, false, false, 9, 8, 14, 5);
        check("abyss", 250, 1, 7, 1, null, 4, null, false, false, false, false, 51, 47, 50, 56);
        check("abyss", 1000, 5, 25, 3, null, 10, null, false, false, false, false, 50, 50, 50, 51);
        check("memory", 10000, 50, 250, 45, null, 210, null, false, false, false, false, 51, 50, 50, 52);
        check("general", 100000, 700, 2500, 1, 1, 4, 4, false, false, false, false, 50, 50, 50, 50);
        check("collab", 45, 0, 0, 1, 0, 4, 0, false, false, false, false, 32, 26, 50, 21);
        check("general", 45, 0, 0, 1, null, 4, null, false, false, false, false, 24, 24, null, null);
        check("jack", 90, 0, 3, null, null, 4, null, true, false, false, false, 51, 37, 50, 71);
        check("memory", 59, 0, 2, 45, null, 210, null, false, true, false, false, 52, 40, 50, 69);
        check("general", 120, 2, 3, 2, 2, 8, 3, false, false, false, false, 75, 81, 70, 71);
        check("general", 0, 0, 0, 1, null, 4, null, false, false, false, false, null, null, null, null);
        check("general", 10, 6, 6, 1, null, 4, null, false, false, false, true, null, null, null, null);
        check("general", 100, 1, 2, 1, 2, 4, null, false, false, false, true, null, null, null, null);
        check("general", 100, 2, 2, 2, 0, 4, null, false, false, false, true, null, null, null, null);
        check("general", 100, 0, 2, 1, null, 4, 3, false, false, false, true, null, null, null, null);
        check("abyss", 100, 0, 2, 1, null, 1001, null, false, false, false, true, null, null, null, null);
        check("general", 0, 1, 0, 1, null, 4, null, false, false, false, true, null, null, null, null);
        check("general", 1000001, 0, 0, 1, null, 4, null, false, false, false, true, null, null, null, null);
        check("collab", 100, 1, 2, 1001, 1, 4, null, false, false, false, true, null, null, null, null);
        // 各池總件數預設（庫咪 2027-01-02 糾正：一般/聯動/傑克 1/2、
        // 深淵 1/4、舊賽季 45/210；傑克只有金紋大觸是金皮）
        String[][] defaults = {{"general", "1", "2"}, {"memory", "45", "210"},
                {"abyss", "1", "4"}, {"collab", "1", "2"}, {"jack", "1", "2"}};
        for (String[] d : defaults) {
            int[] totals = LuckCalculator.defaultTotals(d[0]);
            if (totals[0] != Integer.parseInt(d[1]) || totals[1] != Integer.parseInt(d[2])) {
                throw new AssertionError("defaultTotals " + d[0] + " 預期 "
                        + d[1] + "/" + d[2] + " 實際 " + totals[0] + "/" + totals[1]);
            }
            passed++;
            System.out.println("OK defaultTotals " + d[0] + " -> " + totals[0] + "/" + totals[1]);
        }
        // 標籤門檻
        String[][] labels = {{"100", "歐皇"}, {"80", "歐皇"}, {"79", "偏歐"},
                {"65", "偏歐"}, {"64", "普通"}, {"45", "普通"},
                {"44", "偏非"}, {"30", "偏非"}, {"29", "非酋"}, {"0", "非酋"}};
        for (String[] pair : labels) {
            String got = LuckCalculator.labelFor(Integer.parseInt(pair[0]));
            if (!got.equals(pair[1])) {
                throw new AssertionError("label " + pair[0] + " 預期 " + pair[1] + " 實際 " + got);
            }
            passed++;
        }
        System.out.println("全部 " + passed + " 項測試通過");
    }
}
