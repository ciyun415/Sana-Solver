import uk.ciyun.sanasolver.LuckOcrParser;

import java.util.Arrays;
import java.util.List;

/** LuckOcrParser 單元測試：彙總句、池別錨點、不確定不猜、讀不到抽數。 */
public class LuckOcrParserTest {

    private static int passed = 0;

    private static void check(String name, String text,
                              Integer expN, Integer expS, Integer expA, String expPool) {
        LuckOcrParser.Result r = LuckOcrParser.parse(text);
        if (!eq(r.n, expN) || !eq(r.s, expS) || !eq(r.a, expA)
                || (expPool == null ? r.pool != null : !expPool.equals(r.pool))) {
            throw new AssertionError(name + " 預期 n=" + expN + " s=" + expS
                    + " a=" + expA + " pool=" + expPool
                    + " 實際 n=" + r.n + " s=" + r.s + " a=" + r.a + " pool=" + r.pool);
        }
        passed++;
        System.out.println("OK " + name + " -> n=" + r.n + " s=" + r.s
                + " a=" + r.a + " pool=" + r.pool);
    }

    private static void checkPity(String name, String text, boolean expPity) {
        LuckOcrParser.Result r = LuckOcrParser.parse(text);
        if (r.pityCountdown != expPity) {
            throw new AssertionError(name + " 預期 pity=" + expPity
                    + " 實際 pity=" + r.pityCountdown);
        }
        passed++;
        System.out.println("OK " + name + " -> pity=" + r.pityCountdown);
    }

    private static boolean eq(Integer x, Integer y) {
        return x == null ? y == null : x.equals(y);
    }


    private static LuckOcrParser.Result res(Integer n, Integer s, Integer a,
                                            String pool, int anchor) {
        LuckOcrParser.Result r = new LuckOcrParser.Result();
        r.n = n; r.s = s; r.a = a; r.pool = pool; r.poolAnchor = anchor;
        return r;
    }

    private static void checkMerge(String name, List<LuckOcrParser.Result> in,
                                   Integer expN, Integer expS, Integer expA,
                                   String expPool, boolean expConflict) {
        LuckOcrParser.Result r = LuckOcrParser.mergeResults(in);
        if (!eq(r.n, expN) || !eq(r.s, expS) || !eq(r.a, expA)
                || (expPool == null ? r.pool != null : !expPool.equals(r.pool))
                || r.conflict != expConflict) {
            throw new AssertionError(name + " 預期 n=" + expN + " s=" + expS
                    + " a=" + expA + " pool=" + expPool + " conflict=" + expConflict
                    + " 實際 n=" + r.n + " s=" + r.s + " a=" + r.a
                    + " pool=" + r.pool + " conflict=" + r.conflict
                    + " fields=" + r.conflictFields);
        }
        passed++;
        System.out.println("OK " + name + " -> n=" + r.n + " s=" + r.s
                + " a=" + r.a + " pool=" + r.pool + " conflict=" + r.conflict);
    }

    public static void main(String[] args) {
        // 標準彙總句（記憶珍寶單一候選）
        check("彙總句記憶珍寶",
                "記憶珍寶・舊賽季 已開啟2070件，共獲得12件稀世道具和50件奇珍道具",
                2070, 12, 50, "memory");
        // 簡體變體
        check("簡體彙總句",
                "记忆珍宝 已开启500件，共获得2件稀世道具和13件奇珍道具",
                500, 2, 13, "memory");
        // 傑克皮名錨點：左側列表同時有記憶珍寶/深淵，皮名出現歸傑克
        check("傑克皮名錨點",
                "記憶珍寶 深淵珍寶 金紋大觸 已開啟250件，共獲得1件稀世道具和6件奇珍道具",
                250, 1, 6, "jack");
        check("傑克綠紋錨點",
                "綠紋大觸 已開啟60件，共獲得0件稀世道具和1件奇珍道具",
                60, 0, 1, "jack");
        // 精華積分錨點 → 一般賽季（即使同時讀到賽季精華字樣）
        check("精華積分錨點",
                "第四十五賽季・精華1 精華積分 120 已開啟59件，共獲得0件稀世道具和2件奇珍道具",
                59, 0, 2, "general");
        // 深淵單一候選
        check("深淵珍寶",
                "深淵珍寶III 已開啟59件，共獲得0件稀世道具和2件奇珍道具",
                59, 0, 2, "abyss");
        // 聯動單一候選
        check("聯動精華",
                "聯動精華 已開啟180件，共獲得0件稀世道具和5件奇珍道具",
                180, 0, 5, "collab");
        // 多池名不確定不猜（左側列表全讀到、無錨點）
        check("多池名不猜",
                "一般賽季精華 記憶珍寶 深淵珍寶 聯動精華 傑克精華 "
                        + "已開啟100件，共獲得1件稀世道具和3件奇珍道具",
                100, 1, 3, null);
        // 無池名不猜
        check("無池名不猜",
                "已開啟100件，共獲得1件稀世道具和3件奇珍道具",
                100, 1, 3, null);
        // 讀不到抽數（池子主畫面）
        check("讀不到抽數", "記憶珍寶・舊賽季 抽取 單抽 十連", null, null, null, "memory");
        check("空文字", "", null, null, null, null);
        // CJK 之間被插入空白 + 全形數字
        check("空白與全形數字",
                "深 淵 珍 寶 已 開 啟 ５９ 件 ， 共 獲 得 ０ 件 稀 世 道 具 和 ２ 件 奇 珍 道 具",
                59, 0, 2, "abyss");
        // 數字裡 O 誤讀
        check("O誤讀",
                "深淵珍寶 已開啟2O7O件，共獲得12件稀世道具和5O件奇珍道具",
                2070, 12, 50, "abyss");
        // 開啟X件 變體（無「已」）
        check("開啟變體",
                "深淵珍寶 開啟113件，共獲得0件稀世道具和4件奇珍道具",
                113, 0, 4, "abyss");
        // 稀世/奇珍數字在字後
        check("數字在字後",
                "記憶珍寶 已開啟300件 稀世 3 奇珍 8",
                300, 3, 8, "memory");


        // 數字內空白（左下小字 OCR 常把數字拆開）
        check("數字內空白",
                "已開啟1 71件，共獲得1件稀世道具和5件奇珍道具",
                171, 1, 5, null);
        check("數字內空白四位",
                "記憶珍寶・舊賽季 已開啟2 183件，共獲得12件稀世道具和55件奇珍道具",
                2183, 12, 55, "memory");
        // 千分位逗號
        check("千分位逗號",
                "記憶珍寶・舊賽季 已開啟2,183件，共獲得12件稀世道具和55件奇珍道具",
                2183, 12, 55, "memory");
        // 已開啟了 / 開啟了
        check("已開啟了",
                "深淵珍寶 已開啟了59件，共獲得0件稀世道具和2件奇珍道具",
                59, 0, 2, "abyss");
        check("開啟了",
                "深淵珍寶 開啟了113件，共獲得0件稀世道具和4件奇珍道具",
                113, 0, 4, "abyss");
        // 稀世道具與奇珍
        check("稀世與奇珍",
                "已開啟171件，共獲得1件稀世道具與5件奇珍道具",
                171, 1, 5, null);
        // 彙總句拆行（數字也被拆行）
        check("彙總句拆行",
                "記憶珍寶・舊賽季\n已開啟2\n183件，共獲得：\n12件稀世道具和\n55件奇珍道具",
                2183, 12, 55, "memory");
        // 數字內空白不可把抽數誤當稀世（span 防誤抓不退步）
        check("空白防誤抓",
                "記憶珍寶 已開啟3 00件 稀世 3 奇珍 8",
                300, 3, 8, "memory");

        // ---- 多路投票合併（第一路=左下裁切，優先序最高）----
        // 多數決：三路讀 171、一路誤讀 17
        checkMerge("投票多數決", Arrays.asList(
                res(171, 1, 5, null, 0), res(171, 1, 5, null, 0),
                res(17, 1, 5, null, 0), res(171, null, null, "general", 1)),
                171, 1, 5, "general", true);
        // 平手優先左下裁切路（第一路）
        checkMerge("平手優先左下", Arrays.asList(
                res(171, 1, 5, null, 0), res(17, 1, 5, null, 0)),
                171, 1, 5, null, true);
        // 左下沒讀到該欄、平手優先完整三數的路
        checkMerge("平手優先完整路", Arrays.asList(
                res(null, 1, 5, null, 0), res(17, null, null, null, 0),
                res(171, 1, 5, null, 0)),
                171, 1, 5, null, true);
        // 各路一致不標衝突
        checkMerge("一致無衝突", Arrays.asList(
                res(2183, 12, 55, "memory", 2), res(2183, 12, 55, null, 0),
                res(2183, null, 55, null, 0)),
                2183, 12, 55, "memory", false);
        // 池別錨點優先：單一明確池名深淵(2) 勝過精華積分(1)
        // （精華積分在主畫面可能是全域貨幣，不能壓過明確池名）
        checkMerge("錨點強弱", Arrays.asList(
                res(171, 1, 5, "abyss", 2), res(171, 1, 5, "general", 1)),
                171, 1, 5, "abyss", false);
        // 傑克皮名(3) 勝過精華積分(1)
        checkMerge("傑克錨點最強", Arrays.asList(
                res(250, 1, 6, "general", 1), res(250, 1, 6, "jack", 3)),
                250, 1, 6, "jack", false);
        // 同強度（單一明確池名）多數決
        checkMerge("同強度多數", Arrays.asList(
                res(2183, 12, 55, "memory", 2), res(2183, 12, 55, "memory", 2),
                res(2183, 12, 55, "abyss", 2)),
                2183, 12, 55, "memory", false);
        // 同強度平手不猜
        checkMerge("同強度平手不猜", Arrays.asList(
                res(100, 1, 3, "memory", 2), res(100, 1, 3, "abyss", 2)),
                100, 1, 3, null, false);
        // 最強層互相矛盾平手不猜
        checkMerge("強錨點矛盾不猜", Arrays.asList(
                res(100, 1, 3, "general", 1), res(100, 1, 3, "jack", 3),
                res(100, 1, 3, "general", 3)),
                100, 1, 3, null, false);
        // 全沒讀到
        checkMerge("全空合併", Arrays.asList(
                res(null, null, null, null, 0), res(null, null, null, null, 0)),
                null, null, null, null, false);


        // ---- 深淵 1金5紫奇珍讀不到的失敗模式（庫咪實測回報，模擬誤讀）----
        check("奇珍誤讀奇珠",
                "深淵珍寶 已開啟200件，共獲得：1件稀世道具和5件奇珠道具",
                200, 1, 5, "abyss");
        check("奇珍5誤讀S",
                "深淵珍寶 已開啟200件，共獲得：1件稀世道具和S件奇珍道具",
                200, 1, 5, "abyss");
        check("奇珍道貝",
                "深淵珍寶 已開啟200件，共獲得：1件稀世道具和5件奇珍道貝",
                200, 1, 5, "abyss");
        check("奇珍二字漏讀後備",
                "深淵珍寶 已開啟200件，共獲得：1件稀世道具和5件道具",
                200, 1, 5, "abyss");
        check("奇珍8誤讀B",
                "深淵珍寶 已開啟200件，共獲得：1件稀世道具和B件奇珍道具",
                200, 1, 8, "abyss");
        check("奇珍2誤讀Z",
                "深淵珍寶 已開啟200件，共獲得：1件稀世道具和Z件奇珍道具",
                200, 1, 2, "abyss");
        check("數字間S還原",
                "深淵珍寶 已開啟1S1件，共獲得1件稀世道具和5件奇珍道具",
                151, 1, 5, "abyss");
        // 逐欄互補：多數路 a 缺失、少數路讀到 a，合併要補上不丟掉
        checkMerge("投票補齊奇珍", Arrays.asList(
                res(200, 1, null, "abyss", 2), res(200, 1, null, null, 0),
                res(null, null, 5, null, 0)),
                200, 1, 5, "abyss", false);
        checkMerge("投票補齊抽數稀世", Arrays.asList(
                res(null, null, 5, null, 0), res(200, null, 5, null, 0),
                res(null, 1, null, null, 0)),
                200, 1, 5, null, false);

        // ---- 池子主畫面保底倒數誤抓（庫咪實測截圖，2027-01-02）----
        // 左下裁切路原始文字：保底句+開啟按鈕，數字全不可抓
        check("主畫面保底原始文字",
                "(全收集)\n下(e)\n再開啟39件必得奇珍及以上道具\n"
                        + "再開啟231件必得稀世道具\n開啟1個\n96",
                null, null, null, null);
        checkPity("主畫面保底旗標",
                "再開啟39件必得奇珍及以上道具 再開啟231件必得稀世道具 開啟1個 96",
                true);
        // 深淵主畫面：明確池名勝過精華積分，保底/按鈕數字不抓
        check("深淵主畫面不誤判",
                "深淵珍寶 X 再開啟39件必得奇珍及以上道具 "
                        + "再開啟231件必得稀世道具 開啟1個 96 精華積分107",
                null, null, null, "abyss");
        // 合併：全圖路深淵明確池名(2)、右上路精華積分(1) => 深淵
        checkMerge("合併深淵勝精華積分", Arrays.asList(
                res(null, null, null, "abyss", 2),
                res(null, null, null, "general", 1),
                res(null, null, null, "general", 1)),
                null, null, null, "abyss", false);
        // 一般賽季紀錄頁型：左側列表多池名+精華積分+彙總句 => general
        check("一般賽季紀錄頁",
                "一般賽季精華 記憶珍寶 深淵珍寶 聯動精華 傑克精華 精華積分107 "
                        + "已開啟171件，共獲得1件稀世道具和5件奇珍道具",
                171, 1, 5, "general");
        // 彙總句與保底句同時出現，只抓彙總句數字
        check("彙總與保底並存",
                "深淵珍寶 已開啟59件，共獲得1件稀世道具和5件奇珍道具 "
                        + "再開啟39件必得奇珍及以上道具 再開啟231件必得稀世道具",
                59, 1, 5, "abyss");
        // 字後緊鄰格式仍可讀（冒號）
        check("稀世奇珍冒號格式",
                "記憶珍寶 已開啟300件 稀世：3 奇珍：8",
                300, 3, 8, "memory");
        // 字後數字不跨「道具開啟」抓按鈕的 1
        check("稀世道具開啟不誤抓",
                "稀世道具開啟1個 96",
                null, null, null, null);

        System.out.println("全部 " + passed + " 項測試通過");
    }
}
