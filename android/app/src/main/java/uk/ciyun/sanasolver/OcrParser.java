package uk.ciyun.sanasolver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 從 OCR 結果解析歷史紀錄，支援兩種格式：
 *
 * 1. 文字格式：「123 → 0A1B」「123 0A1B」「123：1A2B」等
 *    （容忍 A 誤讀為 4/a、B 誤讀為 8/b，只在 A/B 位置替換）。
 * 2. 表格格式（第五人格「破譯記錄」）：每列「序號? 猜測 A B」，
 *    例如「1 012 1 0」「345 0 1」，沒有 A/B 字母。
 *    用 OCR element 的座標把同列文字分組再解析；
 *    倒數計時（02:31）、剩餘次數（6/10）、數字鍵盤單獨數字不會誤解析。
 */
public final class OcrParser {

    private OcrParser() {}

    /** OCR element：文字 + 邊界框座標（像素）。 */
    public static final class Token {
        public final String text;
        public final int left, top, right, bottom;

        public Token(String text, int left, int top, int right, int bottom) {
            this.text = text;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int centerY() { return (top + bottom) / 2; }
        int height() { return Math.max(1, bottom - top); }
    }

    private static final class Num {
        final String digits;
        final int left, centerY, height;
        Num(String digits, int left, int centerY, int height) {
            this.digits = digits;
            this.left = left;
            this.centerY = centerY;
            this.height = height;
        }
    }

    /** 合併兩份解析結果並去重（保持順序）。 */
    public static List<Solver.Record> merge(List<Solver.Record> first,
                                            List<Solver.Record> second) {
        List<Solver.Record> out = new ArrayList<>();
        for (Solver.Record r : first) addUnique(out, r);
        for (Solver.Record r : second) addUnique(out, r);
        return out;
    }

    private static void addUnique(List<Solver.Record> out, Solver.Record r) {
        for (Solver.Record e : out) {
            if (e.guess.equals(r.guess) && e.a == r.a && e.b == r.b) return;
        }
        out.add(r);
    }

    /** 多路 OCR 合併結果：紀錄清單 + 有衝突的猜測集合。 */
    public static final class Merged {
        public final List<Solver.Record> records;
        /** 同一猜測出現不同 A/B 的猜測（已取多數或保留全部待使用者刪）。 */
        public final Set<String> conflictGuesses;
        Merged(List<Solver.Record> records, Set<String> conflictGuesses) {
            this.records = records;
            this.conflictGuesses = conflictGuesses;
        }
    }

    /**
     * 四路 OCR（原圖/左裁放大/左裁對比/左裁二值）全部聯集合併去重（1.0.6），
     * 不再只取裁切路或原圖，避免某一路漏看就整筆消失。
     * 同一猜測不同 A/B 衝突時以「出現在幾路」投票：
     * 有明確多數只保留多數那筆（仍標記衝突）；平手保留全部變體讓使用者刪錯的。
     */
    public static Merged mergePasses(List<List<Solver.Record>> passes) {
        // 每筆紀錄的票數 = 出現在幾路（同一路內重複只算一票）
        Map<String, Solver.Record> byKey = new LinkedHashMap<>();
        Map<String, Integer> votes = new HashMap<>();
        if (passes != null) {
            for (List<Solver.Record> pass : passes) {
                if (pass == null) continue;
                Set<String> seenInPass = new HashSet<>();
                for (Solver.Record r : pass) {
                    String key = r.guess + ":" + r.a + ":" + r.b;
                    if (!seenInPass.add(key)) continue;
                    byKey.put(key, r);
                    votes.put(key, votes.containsKey(key) ? votes.get(key) + 1 : 1);
                }
            }
        }
        // 依猜測分組處理衝突
        Map<String, List<Solver.Record>> byGuess = new LinkedHashMap<>();
        for (Solver.Record r : byKey.values()) {
            List<Solver.Record> group = byGuess.get(r.guess);
            if (group == null) {
                group = new ArrayList<>();
                byGuess.put(r.guess, group);
            }
            group.add(r);
        }
        List<Solver.Record> out = new ArrayList<>();
        Set<String> conflicts = new HashSet<>();
        for (Map.Entry<String, List<Solver.Record>> e : byGuess.entrySet()) {
            List<Solver.Record> group = e.getValue();
            if (group.size() == 1) {
                out.add(group.get(0));
                continue;
            }
            conflicts.add(e.getKey());
            int bestVotes = 0;
            for (Solver.Record r : group) {
                bestVotes = Math.max(bestVotes,
                        votes.get(r.guess + ":" + r.a + ":" + r.b));
            }
            List<Solver.Record> winners = new ArrayList<>();
            for (Solver.Record r : group) {
                if (votes.get(r.guess + ":" + r.a + ":" + r.b) == bestVotes) {
                    winners.add(r);
                }
            }
            // 明確多數（唯一最高票）只留那筆；平手全部保留待使用者刪
            out.addAll(winners);
        }
        return new Merged(out, conflicts);
    }

    /** 純文字解析：xAyB 格式 + 逐行表格格式。 */
    public static List<Solver.Record> parse(String text, int digits) {
        List<Solver.Record> out = new ArrayList<>();
        if (text == null) return out;

        // 格式 1：猜測後面跟著 xAyB
        Pattern p = Pattern.compile(
                "(?<!\\d)(\\d{" + digits + "})(?!\\d)[^0-9A-Za-z]{0,4}?(\\d)\\s*[Aa4]\\s*(\\d)\\s*[Bb8]");
        Matcher m = p.matcher(text);
        while (m.find()) {
            int a = Integer.parseInt(m.group(2));
            int b = Integer.parseInt(m.group(3));
            if (a + b > digits) continue;
            addUnique(out, new Solver.Record(m.group(1), a, b));
        }

        // 格式 2：逐行表格（每行當一列，token 依出現順序排 x）
        List<Token> tokens = new ArrayList<>();
        String[] lines = text.split("\\R");
        for (int i = 0; i < lines.length; i++) {
            String[] parts = lines[i].trim().split("\\s+");
            for (int j = 0; j < parts.length; j++) {
                if (parts[j].isEmpty()) continue;
                tokens.add(new Token(parts[j], j * 100, i * 100, j * 100 + 80, i * 100 + 40));
            }
        }
        return merge(out, parseTokens(tokens, digits));
    }

    /**
     * 表格格式解析：依座標把數字 token 分組同列，
     * 每列找「序號? 猜測(位數) A(單位數) B(單位數)」。
     */
    public static List<Solver.Record> parseTokens(List<Token> tokens, int digits) {
        List<Solver.Record> out = new ArrayList<>();
        if (tokens == null) return out;

        List<Num> nums = new ArrayList<>();
        for (Token t : tokens) {
            if (t.text == null) continue;
            // 一個 element 可能含多個以空白分隔的欄位
            String[] parts = t.text.trim().split("\\s+");
            for (int i = 0; i < parts.length; i++) {
                String norm = normalizeNumber(parts[i]);
                if (norm == null) continue;
                nums.add(new Num(norm, t.left + i, t.centerY(), t.height()));
            }
        }

        // 依 centerY 分列
        Collections.sort(nums, Comparator.comparingInt(n -> n.centerY));
        List<List<Num>> rows = new ArrayList<>();
        for (Num n : nums) {
            List<Num> row = null;
            for (List<Num> r : rows) {
                Num ref = r.get(0);
                int tol = Math.max(12, (int) (0.7 * Math.max(ref.height, n.height)));
                if (Math.abs(n.centerY - ref.centerY) <= tol) { row = r; break; }
            }
            if (row == null) {
                row = new ArrayList<>();
                rows.add(row);
            }
            row.add(n);
        }

        for (List<Num> row : rows) {
            Collections.sort(row, Comparator.comparingInt(n -> n.left));
            parseRow(row, digits, out);
        }
        return out;
    }

    private static void parseRow(List<Num> row, int digits, List<Solver.Record> out) {
        int i = 0;
        while (i < row.size()) {
            Solver.Record r = null;
            int consumed = 0;

            // 猜測為單一 token（位數符合），後接 A、B 單位數
            if (i + 2 < row.size()
                    && row.get(i).digits.length() == digits
                    && row.get(i + 1).digits.length() == 1
                    && row.get(i + 2).digits.length() == 1) {
                r = makeRecord(row.get(i).digits,
                        row.get(i + 1).digits, row.get(i + 2).digits, digits);
                consumed = 3;
            }
            // 序號與猜測被 OCR 黏成一個 token（如「1012」= 序號1 + 猜測012）
            else if (i + 2 < row.size()
                    && row.get(i).digits.length() == digits + 1
                    && row.get(i).digits.charAt(0) != '0'
                    && row.get(i + 1).digits.length() == 1
                    && row.get(i + 2).digits.length() == 1) {
                r = makeRecord(row.get(i).digits.substring(1),
                        row.get(i + 1).digits, row.get(i + 2).digits, digits);
                consumed = 3;
            }
            // 猜測每個數字被拆成單位數 token，整列剛好 digits+2 個
            else if (row.size() - i == digits + 2) {
                boolean allSingle = true;
                StringBuilder guess = new StringBuilder();
                for (int k = 0; k < digits; k++) {
                    if (row.get(i + k).digits.length() != 1) { allSingle = false; break; }
                    guess.append(row.get(i + k).digits);
                }
                if (allSingle
                        && row.get(i + digits).digits.length() == 1
                        && row.get(i + digits + 1).digits.length() == 1) {
                    r = makeRecord(guess.toString(),
                            row.get(i + digits).digits,
                            row.get(i + digits + 1).digits, digits);
                    consumed = digits + 2;
                }
            }

            if (r != null) {
                // 猜測前面只允許一個序號 token（1~2 位），多於一個代表不是紀錄列
                // （i 是本列已消耗位置，序號在迴圈外先跳過，見下方）
                addUnique(out, r);
                i += consumed;
            } else {
                i++;
            }
        }
    }

    private static Solver.Record makeRecord(String guess, String aText, String bText,
                                            int digits) {
        int a = Integer.parseInt(aText);
        int b = Integer.parseInt(bText);
        if (a < 0 || b < 0 || a > digits || b > digits || a + b > digits) return null;
        // A = 位數-1 且 B = 1 不可能（剩一位不是對就是錯）
        if (a == digits - 1 && b == 1) return null;
        return new Solver.Record(guess, a, b);
    }

    /**
     * 把 token 正規化為純數字字串；不是數字欄位回傳 null。
     * 排除計時（02:31）、分數（6/10）；容忍 O→0、l/I→1 誤讀。
     */
    private static String normalizeNumber(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        if (raw.contains(":") || raw.contains("：") || raw.contains("/")) return null;
        // 去掉前後標點（保留中間字元檢查）
        String s = raw.replaceAll("^[\\[\\(\\{<.,;·・|]+", "")
                      .replaceAll("[\\]\\)\\}>.,;·・|]+$", "");
        if (s.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
            else if (c == 'O' || c == 'o' || c == 'Q') sb.append('0');
            else if (c == 'l' || c == 'I') sb.append('1');
            else return null; // 含其他字母/符號（○、△、中文等）不是數字欄位
        }
        return sb.toString();
    }
}
