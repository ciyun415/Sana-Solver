import uk.ciyun.sanasolver.UpdateChecker;

/** UpdateChecker 版本比較單元測試：javac 後直接 java 執行，失敗丟 AssertionError。 */
public class UpdateCheckerTest {

    private static int passed = 0;

    private static void check(String name, String a, String b, int expectedSign) {
        int got = Integer.signum(UpdateChecker.compareVersions(a, b));
        if (got != expectedSign) {
            throw new AssertionError(name + " compareVersions(" + a + ", " + b
                    + ") 預期符號 " + expectedSign + " 實際 " + got);
        }
        passed++;
        System.out.println("OK " + name + " -> " + got);
    }

    private static void checkNewer(String name, String latest, String current, boolean expected) {
        boolean got = UpdateChecker.isNewer(latest, current);
        if (got != expected) {
            throw new AssertionError(name + " isNewer(" + latest + ", " + current
                    + ") 預期 " + expected + " 實際 " + got);
        }
        passed++;
        System.out.println("OK " + name + " -> " + got);
    }

    public static void main(String[] args) {
        // v 前綴
        check("v前綴相等", "v1.1.1", "1.1.1", 0);
        check("v前綴較新", "v1.1.2", "1.1.1", 1);
        check("大寫V前綴", "V2.0.0", "1.9.9", 1);
        // 基本逐段比較
        check("patch較新", "1.1.2", "1.1.1", 1);
        check("patch較舊", "1.1.0", "1.1.1", -1);
        check("minor數字比較非字典序", "1.10.0", "1.9.9", 1);
        check("major較新", "2.0.0", "1.99.99", 1);
        // 段數不同補 0
        check("段數不同相等", "1.1", "1.1.0", 0);
        check("段數不同較新", "1.1.1", "1.1", 1);
        check("四段版本", "1.1.1.1", "1.1.1", 1);
        // 目前實況：GitHub 最新 v1.0.7 < 目前 1.1.1，不是新版
        check("github舊版較舊", "v1.0.7", "1.1.1", -1);
        checkNewer("github舊版非新版", "v1.0.7", "1.1.1", false);
        checkNewer("未來新版偵測", "v1.2.0", "1.1.1", true);
        checkNewer("同版非新版", "v1.1.1", "1.1.1", false);
        // beta 後綴：核心相同時正式版 > 預發布
        check("beta小於正式版", "1.2.0-beta.1", "1.2.0", -1);
        check("正式版大於beta", "1.2.0", "1.2.0-beta.1", 1);
        check("beta核心較新仍較新", "1.2.0-beta.1", "1.1.1", 1);
        check("beta段數比較", "1.2.0-beta.2", "1.2.0-beta.10", -1);
        check("alpha小於beta", "1.2.0-alpha", "1.2.0-beta", -1);
        // build metadata 忽略、空白與異常輸入不丟例外
        check("build metadata忽略", "1.1.1+build5", "1.1.1", 0);
        check("前後空白", " v1.1.2 ", "1.1.1", 1);
        check("空字串以0計", "", "0.0.0", 0);
        check("null以0計", null, "0.0.1", -1);

        System.out.println("UpdateCheckerTest 全部通過：" + passed + " 項");
    }
}
