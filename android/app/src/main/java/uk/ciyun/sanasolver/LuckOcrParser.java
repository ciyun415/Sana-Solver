package uk.ciyun.sanasolver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 珍寶試算 OCR 文字解析：彙總句「已開啟X件，共獲得Y件稀世道具和Z件奇珍道具」
 * 與池別錨點，移植自網頁版 06-idv-luck.js 的 ocrParse，並容忍 OCR 常見變體
 * （簡體、全形數字、數字裡的 O/l 誤讀、CJK 之間被插入空白）。
 *
 * 池別錨點：金紋大觸/綠紋大觸/白紋大觸→jack 最強；深淵/聯動/傑克/記憶珍寶/
 * 賽季精華單一明確候選次之；「精華積分」最弱（主畫面也可能是全域貨幣顯示），
 * 只在沒有單一明確候選時才判 general。多候選且無精華積分、或無錨點 pool=null 不亂猜。
 * 池子主畫面的保底倒數句（再開啟X件必得…道具）與開啟按鈕（開啟1個/10個）
 * 會先剔除再解析數字，避免誤抓保底剩餘件數與按鈕數字。
 */
public final class LuckOcrParser {

    private LuckOcrParser() {}

    public static final class Result {
        /** null = 沒讀到。 */
        public Integer n, s, a;
        /** null = 判斷不出池別，呼叫端保留目前池別並提示使用者確認。 */
        public String pool;
        public String name = "";
        /** 池別錨點強度：3=傑克皮名、2=單一明確池名候選、1=精華積分、0=無。 */
        public int poolAnchor = 0;
        /** 讀到池子主畫面保底倒數句（再開啟X件必得…），呼叫端可據此提示點保底倒數旁小箭頭切換彙總顯示。 */
        public boolean pityCountdown = false;
        /** 多路合併時有欄位各路讀到不同數字（mergeResults 設定）。 */
        public boolean conflict = false;
        /** 衝突欄位標籤，如「抽數、稀世」，無衝突為空字串。 */
        public String conflictFields = "";

        public boolean hasAnyNumber() {
            return n != null || s != null || a != null;
        }
    }

    public static Result parse(String text) {
        Result r = new Result();
        if (text == null) return r;
        String t = normalize(text);

        // 池子主畫面保底倒數句與開啟按鈕先剔除再解析數字，否則
        // 「再開啟39件必得奇珍…」的 39 會被誤當抽數、「開啟1個」的 1 誤當稀世。
        // 彙總句「已開啟X件，共獲得…」不含必得，不會被誤刪。
        r.pityCountdown = contains(t,
                "(?:再\\s*)?(?:開啟|开启)\\s*\\d{1,6}\\s*件\\s*必得");
        String tn = t.replaceAll(
                "(?:再\\s*)?(?:開啟|开启)\\s*\\d{1,6}\\s*件\\s*必得\\s*"
                        + "(?:奇珍|奇珠|稀世|稀士)?\\s*(?:及以上)?\\s*"
                        + "(?:道具|道貝|道贝)?",
                " ");
        // 開啟按鈕「開啟1個 96」「開啟10個 960」連同後面價格數字一起剔除；
        // (?<!已) 避免誤傷「已開啟1個…」這類寫法
        tn = tn.replaceAll(
                "(?<!已)(?:開啟|开启)\\s*(?:10|1)\\s*(?:個|个)(?:\\s*\\d{1,6})?",
                " ");

        int[] nSpan = new int[]{-1, -1};
        // 已開啟優先；後接「件必得」的是保底倒數（再被誤讀成已時也擋下）
        r.n = numSpan(tn, "(?:已開啟|已开启|opened|draws?)\\s*了?\\s*(\\d{1,6})"
                + "(?!\\s*件\\s*必得)", nSpan);
        // 後備「開啟N件」不得是「再開啟」的一部分，也不得後接必得
        if (r.n == null) r.n = numSpan(tn,
                "(?<!再)(?<!已)(?:開啟|开启)\\s*了?\\s*(\\d{1,6})\\s*(?:件|抽)(?!\\s*必得)",
                nSpan);
        if (r.n == null) r.n = numSpan(tn, "(\\d{1,6})\\s*(?:件|抽)\\s*(?:共|，|,)", nSpan);

        // 「已開啟300件 稀世 3」時抽數的 300 不能誤當稀世件數：
        // 數字在稀世/奇珍之前的比對若與抽數比對重疊就跳過，改找下一個或字後格式。
        // 字後數字只允許緊鄰格式（稀世 3／稀世：3），不跨「道具開啟」抓遠處數字
        int[] sSpan = new int[]{-1, -1};
        r.s = numSkipSpan(tn, "(\\d{1,4})\\s*(?:件|個|个)?\\s*(?:稀世|稀士|S\\s*-?\\s*tier)",
                sSpan, nSpan);
        if (r.s == null) r.s = numSpan(tn,
                "(?:稀世|稀士|S\\s*-?\\s*tier)\\s*[:：、]?\\s*(\\d{1,4})", sSpan);

        // 「稀世 3 奇珍 8」時稀世的 3 也不能誤當奇珍件數，一併跳過已用掉的數字
        r.a = numSkipSpan(tn, "(\\d{1,4})\\s*(?:件|個|个)?\\s*(?:奇珍|奇珠|A\\s*-?\\s*tier)",
                null, nSpan, sSpan);
        if (r.a == null) r.a = num(tn,
                "(?:奇珍|奇珠|A\\s*-?\\s*tier)\\s*[:：、]?\\s*(\\d{1,4})");
        // 後備：「1件稀世道具和5件道具」奇珍二字漏讀時，稀世之後第二個
        // 「N件…道具」位置推定為奇珍（不與抽數/稀世數字重疊）
        if (r.a == null && sSpan[1] >= 0) {
            r.a = numFromSkipSpan(tn,
                    "(?:和|與|及)?\\s*(\\d{1,4})\\s*(?:件|個|个)\\s*(?:道具|道貝|道贝)",
                    sSpan[1], nSpan, sSpan);
        }

        List<String> cand = new ArrayList<>();
        if (contains(t, "深淵|深渊|abyss")) cand.add("abyss");
        if (contains(t, "聯動|连动|聯名|crossover")) cand.add("collab");
        if (contains(t, "傑克|杰克|jack")) cand.add("jack");
        if (contains(t, "記憶珍寶|记忆珍宝|memory")) cand.add("memory");
        if (contains(t, "賽季\\s*[・.·]?\\s*精華|赛季\\s*[・.·]?\\s*精华|season essence"))
            cand.add("general");

        // 錨點：傑克池本名「記憶珍寶」，三件高級皮都是傑克（金紋大觸/綠紋大觸/白紋大觸），
        // 皮名出現即歸傑克池，不被左側列表的多個池名干擾
        boolean jackSkin = contains(t, "(金|綠|绿|白)(紋|纹)大(觸|触)");
        // 錨點優先序：傑克皮名 > 單一明確池名 > 精華積分。
        // 精華積分在池子主畫面也可能是全域貨幣顯示（深淵主畫面右上也有），
        // 不能壓過明確池名；只在多候選（紀錄頁左側列表全讀到）或無候選時
        // 才用它判一般賽季（第37賽季後賽季精華規則，賽季結束後積分消失）
        if (jackSkin) { r.pool = "jack"; r.poolAnchor = 3; }
        else if (cand.size() == 1) { r.pool = cand.get(0); r.poolAnchor = 2; }
        else if (contains(t, "精華積分|精华积分")) { r.pool = "general"; r.poolAnchor = 1; }
        else { r.pool = null; r.poolAnchor = 0; }

        // 精華實際名稱（可能不完整，僅供待確認顯示參考）
        List<String> seasonNames = new ArrayList<>();
        Matcher m = Pattern.compile(
                "第?[一二三四五六七八九十百0-9]{1,4}賽季\\s*[・.·]?\\s*精華\\s*[0-9]?")
                .matcher(t);
        while (m.find()) seasonNames.add(m.group().replaceAll("\\s+", ""));
        if ("general".equals(r.pool) && !seasonNames.isEmpty()) {
            r.name = seasonNames.get(seasonNames.size() - 1);
        } else if ("memory".equals(r.pool) && contains(t, "記憶珍寶\\s*[・.·]\\s*舊賽季")) {
            r.name = "記憶珍寶・舊賽季";
        } else if ("jack".equals(r.pool)) {
            r.name = "記憶珍寶";
        } else if ("abyss".equals(r.pool)) {
            Matcher am = Pattern.compile("深淵珍寶\\s*[IVX0-9]*").matcher(t);
            if (am.find()) r.name = am.group().replaceAll("\\s+", "");
        } else if ("memory".equals(r.pool)) {
            r.name = "記憶珍寶";
        }
        return r;
    }


    /**
     * 多路 OCR 結果逐欄投票合併。results 依優先序排列（呼叫端把左下彙總句
     * 裁切路放第一）。n/s/a 各自多數決；平手優先第一路（左下裁切）的讀值，
     * 其次優先完整讀到三數的路，再其次最早出現的路。某欄各路讀到不同數字時
     * conflict=true 並列出欄位，不靜默選一個。
     * 池別以錨點強度為準（傑克皮名 3 > 單一明確池名 2 > 精華積分 1），
     * 只看最強那一層：全圖路讀到深淵池名、右上路只讀到精華積分時判深淵。
     * 同強度多路不一致時多數決、平手不猜。
     * 任一路讀到保底倒數句，合併結果 pityCountdown=true。
     */
    public static Result mergeResults(List<Result> results) {
        Result out = new Result();
        if (results == null || results.isEmpty()) return out;
        List<String> conflicts = new ArrayList<>();
        out.n = voteField(results, 0, conflicts, "抽數");
        out.s = voteField(results, 1, conflicts, "稀世");
        out.a = voteField(results, 2, conflicts, "奇珍");
        out.conflict = !conflicts.isEmpty();
        out.conflictFields = String.join("、", conflicts);
        for (Result r : results) out.pityCountdown |= r.pityCountdown;

        int bestAnchor = 0;
        for (Result r : results) bestAnchor = Math.max(bestAnchor, r.poolAnchor);
        if (bestAnchor > 0) {
            Map<String, Integer> votes = new LinkedHashMap<>();
            for (Result r : results) {
                if (r.pool != null && r.poolAnchor == bestAnchor) {
                    votes.merge(r.pool, 1, Integer::sum);
                }
            }
            if (votes.size() == 1) {
                out.pool = votes.keySet().iterator().next();
            } else {
                // 同強度多數決，平手不猜
                String winner = null;
                int winnerVotes = 0;
                boolean tie = false;
                for (Map.Entry<String, Integer> e : votes.entrySet()) {
                    if (e.getValue() > winnerVotes) {
                        winner = e.getKey();
                        winnerVotes = e.getValue();
                        tie = false;
                    } else if (e.getValue() == winnerVotes) {
                        tie = true;
                    }
                }
                out.pool = tie ? null : winner;
            }
            out.poolAnchor = out.pool == null ? 0 : bestAnchor;
            if (out.pool != null) {
                for (Result r : results) {
                    if (out.pool.equals(r.pool) && r.name != null
                            && r.name.length() > out.name.length()) {
                        out.name = r.name;
                    }
                }
            }
        }
        return out;
    }

    private static Integer fieldOf(Result r, int field) {
        return field == 0 ? r.n : field == 1 ? r.s : r.a;
    }

    private static Integer voteField(List<Result> results, int field,
                                     List<String> conflicts, String label) {
        Map<Integer, Integer> votes = new LinkedHashMap<>();
        for (Result r : results) {
            Integer v = fieldOf(r, field);
            if (v != null) votes.merge(v, 1, Integer::sum);
        }
        if (votes.isEmpty()) return null;
        if (votes.size() > 1) conflicts.add(label);
        int maxVotes = 0;
        for (int c : votes.values()) maxVotes = Math.max(maxVotes, c);
        // 平手候選依序比：第一路讀值 > 完整三數路的最早讀值 > 最早出現
        Integer firstPassValue = fieldOf(results.get(0), field);
        if (firstPassValue != null && votes.getOrDefault(firstPassValue, 0) == maxVotes) {
            return firstPassValue;
        }
        for (Result r : results) {
            Integer v = fieldOf(r, field);
            if (v != null && r.n != null && r.s != null && r.a != null
                    && votes.getOrDefault(v, 0) == maxVotes) {
                return v;
            }
        }
        for (Result r : results) {
            Integer v = fieldOf(r, field);
            if (v != null && votes.getOrDefault(v, 0) == maxVotes) return v;
        }
        return null;
    }

    private static String normalize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '０' && c <= '９') c = (char) ('0' + (c - '０'));
            else if (c >= 'Ａ' && c <= 'Ｚ') c = (char) ('A' + (c - 'Ａ'));
            else if (c >= 'ａ' && c <= 'ｚ') c = (char) ('a' + (c - 'ａ'));
            sb.append(c);
        }
        String t = sb.toString()
                .replace("開啓", "開啟").replace("开啓", "开启")
                .replace("啓", "啟");
        // 數字裡的 O/l 誤讀：只在緊鄰數字時還原，避免誤傷英文單字
        t = t.replaceAll("(?<=\\d)[Oo](?=\\d|件|抽)", "0")
                .replaceAll("(?<=\\d)[lI](?=\\d|件|抽)", "1");
        // S→5、B→8、Z→2：只在數字語境還原（夾在數字間、數字後緊鄰件/抽、
        // 或「和S件奇珍」這類件數位置），避免誤傷英文如 S tier
        t = t.replaceAll("(?<=\\d)S(?=\\d|件|抽)", "5")
                .replaceAll("(?<=\\d)B(?=\\d|件|抽)", "8")
                .replaceAll("(?<=\\d)Z(?=\\d|件|抽)", "2")
                .replaceAll("(^|[和與共得：:\\s])S(?=件|抽)", "$15")
                .replaceAll("(^|[和與共得：:\\s])B(?=件|抽)", "$18")
                .replaceAll("(^|[和與共得：:\\s])Z(?=件|抽)", "$12");
        // 千分位逗號（2,183）與數字內空白（1 71、2 183、拆行）先接回完整數字；
        // 只接數字與數字之間，不會把相鄰欄位的數字黏起來（中間隔著 CJK）
        t = t.replaceAll("(?<=\\d)[,，](?=\\d)", "");
        t = t.replaceAll("(?<=\\d)\\s+(?=\\d)", "");
        // 去掉 CJK 之間的空白（OCR 常把每個字拆開），逗號轉空白，空白收斂
        t = t.replaceAll("([\\u4e00-\\u9fff])\\s+(?=[\\u4e00-\\u9fff])", "$1");
        t = t.replaceAll("[，,]", " ");
        t = t.replaceAll("\\s+", " ");
        return t;
    }

    private static Integer num(String t, String regex) {
        return numSpan(t, regex, null);
    }

    /** 同 num，並把數字群組的起訖位置寫入 span（可為 null）。 */
    private static Integer numSpan(String t, String regex, int[] span) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(t);
        if (!m.find()) return null;
        if (span != null) {
            span[0] = m.start(1);
            span[1] = m.end(1);
        }
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 找數字群組不與任一 skipSpans 重疊的第一個比對，位置寫入 outSpan（可為 null）。 */
    private static Integer numSkipSpan(String t, String regex, int[] outSpan,
                                       int[]... skipSpans) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(t);
        while (m.find()) {
            boolean overlap = false;
            for (int[] skip : skipSpans) {
                if (skip[0] >= 0 && m.start(1) < skip[1] && m.end(1) > skip[0]) {
                    overlap = true;
                    break;
                }
            }
            if (overlap) continue;
            if (outSpan != null) {
                outSpan[0] = m.start(1);
                outSpan[1] = m.end(1);
            }
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }


    /** 從 fromIndex 之後找數字群組不與 skipSpans 重疊的第一個比對。 */
    private static Integer numFromSkipSpan(String t, String regex, int fromIndex,
                                           int[]... skipSpans) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(t);
        m.region(Math.max(0, fromIndex), t.length());
        while (m.find()) {
            boolean overlap = false;
            for (int[] skip : skipSpans) {
                if (skip[0] >= 0 && m.start(1) < skip[1] && m.end(1) > skip[0]) {
                    overlap = true;
                    break;
                }
            }
            if (overlap) continue;
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static boolean contains(String t, String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(t).find();
    }
}
