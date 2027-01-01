package uk.ciyun.sanasolver;

import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** 1A2B 解題核心：候選淘汰 + 熵最大化選下一猜（與桌面 solver 邏輯一致）。 */
public final class Solver {

    public static final class Record {
        public final String guess;
        public final int a;
        public final int b;

        public Record(String guess, int a, int b) {
            this.guess = guess;
            this.a = a;
            this.b = b;
        }

        public String serialize() {
            return guess + ":" + a + ":" + b;
        }

        public static Record parse(String s) {
            String[] p = s.split(":");
            if (p.length != 3) return null;
            try {
                return new Record(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        @Override
        public String toString() {
            return guess + " → " + a + "A" + b + "B";
        }
    }

    public static final class Result {
        public final int candidateCount;
        public final String suggestion;      // 建議下一猜，候選 0 時為 null
        public final List<String> candidates; // 候選少量（<=30）時列全部，否則空

        Result(int candidateCount, String suggestion, List<String> candidates) {
            this.candidateCount = candidateCount;
            this.suggestion = suggestion;
            this.candidates = candidates;
        }
    }

    private Solver() {}

    /** 計算 guess 對 answer 的 A/B（重複數字以次數取小值計算）。 */
    public static int[] feedback(String guess, String answer) {
        int n = guess.length();
        int a = 0;
        int[] gc = new int[10];
        int[] ac = new int[10];
        for (int i = 0; i < n; i++) {
            int g = guess.charAt(i) - '0';
            int t = answer.charAt(i) - '0';
            if (g == t) a++;
            gc[g]++;
            ac[t]++;
        }
        int total = 0;
        for (int d = 0; d < 10; d++) total += Math.min(gc[d], ac[d]);
        return new int[]{a, total - a};
    }

    private static String pad(int code, int digits) {
        String s = Integer.toString(code);
        StringBuilder sb = new StringBuilder();
        for (int i = s.length(); i < digits; i++) sb.append('0');
        return sb.append(s).toString();
    }

    private static boolean validShape(String s, boolean allowRepeat, boolean allowLeadingZero) {
        if (!allowLeadingZero && s.charAt(0) == '0') return false;
        if (!allowRepeat) {
            boolean[] seen = new boolean[10];
            for (int i = 0; i < s.length(); i++) {
                int d = s.charAt(i) - '0';
                if (seen[d]) return false;
                seen[d] = true;
            }
        }
        return true;
    }

    /**
     * 依設定與歷史紀錄計算候選與建議。
     * 候選多時抽樣評估熵（猜測池與候選池都抽樣），避免 6 位可重複卡頓；
     * 應在背景執行緒呼叫。
     */
    public static Result solve(int digits, boolean allowRepeat, boolean allowLeadingZero,
                               List<Record> history) {
        int total = 1;
        for (int i = 0; i < digits; i++) total *= 10;

        List<String> cands = new ArrayList<>();
        for (int code = 0; code < total; code++) {
            String s = pad(code, digits);
            if (!validShape(s, allowRepeat, allowLeadingZero)) continue;
            boolean ok = true;
            for (Record r : history) {
                if (r.guess.length() != digits) continue;
                int[] f = feedback(r.guess, s);
                if (f[0] != r.a || f[1] != r.b) { ok = false; break; }
            }
            if (ok) cands.add(s);
        }

        int count = cands.size();
        if (count == 0) return new Result(0, null, new ArrayList<>());
        List<String> listed = count <= 30 ? new ArrayList<>(cands) : new ArrayList<>();
        if (count == 1) return new Result(1, cands.get(0), listed);

        // 無紀錄開局：固定好懂的開局猜（熵同分時抽樣 tie-breaking 會固定選到怪數字如 651）
        boolean hasHistory = false;
        Set<String> guessed = new HashSet<>();
        for (Record r : history) {
            if (r.guess.length() == digits) { hasHistory = true; guessed.add(r.guess); }
        }
        if (!hasHistory) {
            String opening;
            if (allowRepeat && digits >= 4) {
                opening = "001234".substring(0, digits);
            } else {
                opening = (allowLeadingZero ? "012345" : "123456").substring(0, digits);
            }
            return new Result(count, opening, listed);
        }

        // 熵最大化：評估池抽樣
        // 種子隨歷史變化，避免每局抽樣池固定造成同分偏好同一數字
        long seed = 88172645463325252L ^ (digits * 31L + history.size());
        for (Record r : history) seed = seed * 31 + r.serialize().hashCode();
        Random rng = new Random(seed);
        // 已猜過的永遠不再建議（候選淘汰本已排除，猜測池再保險過濾）
        List<String> guessable = new ArrayList<>();
        for (String c : cands) if (!guessed.contains(c)) guessable.add(c);
        if (guessable.isEmpty()) guessable = cands;
        List<String> guessPool = sample(guessable, 300, rng);
        List<String> evalPool = sample(cands, 2000, rng);
        int m = evalPool.size();

        String best = guessPool.get(0);
        double bestEnt = -1;
        double bestExp = Double.MAX_VALUE;
        int[][] buckets = new int[digits + 1][digits + 1];
        for (String g : guessPool) {
            for (int i = 0; i <= digits; i++)
                for (int j = 0; j <= digits; j++) buckets[i][j] = 0;
            for (String c : evalPool) {
                int[] f = feedback(g, c);
                buckets[f[0]][f[1]]++;
            }
            double ent = 0;
            double expRem = 0;
            for (int i = 0; i <= digits; i++) {
                for (int j = 0; j <= digits; j++) {
                    int n = buckets[i][j];
                    if (n == 0) continue;
                    double p = (double) n / m;
                    ent -= p * (Math.log(p) / Math.log(2));
                    expRem += p * n;
                }
            }
            if (ent > bestEnt + 1e-12
                    || (Math.abs(ent - bestEnt) <= 1e-12 && expRem < bestExp)) {
                bestEnt = ent;
                bestExp = expRem;
                best = g;
            }
        }
        return new Result(count, best, listed);
    }

    private static List<String> sample(List<String> src, int max, Random rng) {
        if (src.size() <= max) return src;
        List<String> out = new ArrayList<>(max);
        boolean[] used = new boolean[src.size()];
        while (out.size() < max) {
            int i = rng.nextInt(src.size());
            if (used[i]) continue;
            used[i] = true;
            out.add(src.get(i));
        }
        return out;
    }
}
