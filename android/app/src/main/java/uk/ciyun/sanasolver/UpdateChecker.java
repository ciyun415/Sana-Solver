package uk.ciyun.sanasolver;

/**
 * 版本號比較（純函式，可單元測試；不含網路與 Android 相依）。
 *
 * 規則：
 * - 去掉開頭的 v/V 前綴（GitHub tag 如 v1.2.0）。
 * - 核心版本逐段數字比較，段數不同補 0（1.1 == 1.1.0、1.10.0 > 1.9.9）。
 * - '-' 後為預發布後綴（如 1.2.0-beta.1）：核心相同時，正式版 > 預發布版；
 *   兩邊都是預發布時逐段比較（數字段比數值、文字段比字典序，
 *   數字段視為小於文字段，段數少者較小），比照 semver。
 * - '+' 後的 build metadata 忽略（1.1.1+build == 1.1.1）。
 * - 非數字核心段以 0 計、空字串/null 以 0.0.0 計，不丟例外。
 */
public final class UpdateChecker {

    private UpdateChecker() {}

    /** 回傳負數/0/正數：a < b / a == b / a > b。 */
    public static int compareVersions(String a, String b) {
        Parsed pa = parse(a);
        Parsed pb = parse(b);
        int core = compareCore(pa.core, pb.core);
        if (core != 0) return core;
        return compareSuffix(pa.suffix, pb.suffix);
    }

    /** latest 是否比 current 新。 */
    public static boolean isNewer(String latest, String current) {
        return compareVersions(latest, current) > 0;
    }

    private static final class Parsed {
        final long[] core;
        /** null = 正式版（無 '-' 後綴）。 */
        final String[] suffix;

        Parsed(long[] core, String[] suffix) {
            this.core = core;
            this.suffix = suffix;
        }
    }

    private static Parsed parse(String version) {
        String v = version == null ? "" : version.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        int plus = v.indexOf('+');
        if (plus >= 0) v = v.substring(0, plus);
        String corePart = v;
        String[] suffix = null;
        int dash = v.indexOf('-');
        if (dash >= 0) {
            corePart = v.substring(0, dash);
            String rest = v.substring(dash + 1);
            suffix = rest.isEmpty() ? new String[0] : rest.split("\\.");
        }
        String[] parts = corePart.isEmpty() ? new String[0] : corePart.split("\\.");
        long[] core = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            core[i] = parseNumber(parts[i]);
        }
        return new Parsed(core, suffix);
    }

    private static long parseNumber(String s) {
        if (s == null) return 0;
        String t = s.trim();
        if (t.isEmpty()) return 0;
        try {
            return Long.parseLong(t);
        } catch (NumberFormatException e) {
            // 段裡混了非數字字元時，只取開頭數字（如 "1a" -> 1），全無數字以 0 計
            int end = 0;
            while (end < t.length() && Character.isDigit(t.charAt(end))) end++;
            if (end == 0) return 0;
            try {
                return Long.parseLong(t.substring(0, end));
            } catch (NumberFormatException e2) {
                return 0;
            }
        }
    }

    private static int compareCore(long[] a, long[] b) {
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            long av = i < a.length ? a[i] : 0;
            long bv = i < b.length ? b[i] : 0;
            if (av != bv) return av < bv ? -1 : 1;
        }
        return 0;
    }

    private static int compareSuffix(String[] a, String[] b) {
        if (a == null && b == null) return 0;
        if (a == null) return 1;  // 正式版 > 預發布
        if (b == null) return -1;
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            if (i >= a.length) return -1; // 段數少者較小（1.0.0-alpha < 1.0.0-alpha.1）
            if (i >= b.length) return 1;
            int c = compareSuffixSegment(a[i], b[i]);
            if (c != 0) return c;
        }
        return 0;
    }

    private static int compareSuffixSegment(String a, String b) {
        boolean aNum = isNumeric(a);
        boolean bNum = isNumeric(b);
        if (aNum && bNum) {
            long av = parseNumber(a);
            long bv = parseNumber(b);
            return av == bv ? 0 : (av < bv ? -1 : 1);
        }
        if (aNum) return -1; // semver：數字段 < 文字段
        if (bNum) return 1;
        return a.compareTo(b);
    }

    private static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }
}
