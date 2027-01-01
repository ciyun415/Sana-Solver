import uk.ciyun.sanasolver.OcrParser;
import uk.ciyun.sanasolver.Solver;

import java.util.ArrayList;
import java.util.List;

/** OcrParser 單元測試：javac 後直接 java 執行，失敗丟 AssertionError。 */
public class OcrParserTest {

    private static int passed = 0;

    private static void check(String name, List<Solver.Record> got, String... expected) {
        List<String> gotStr = new ArrayList<>();
        for (Solver.Record r : got) gotStr.add(r.guess + ":" + r.a + ":" + r.b);
        List<String> exp = java.util.Arrays.asList(expected);
        if (!gotStr.equals(exp)) {
            throw new AssertionError(name + " 預期 " + exp + " 實際 " + gotStr);
        }
        passed++;
        System.out.println("OK " + name + " -> " + gotStr);
    }

    private static Solver.Record rec(String guess, int a, int b) {
        return new Solver.Record(guess, a, b);
    }

    private static OcrParser.Token tok(String text, int x, int y) {
        return new OcrParser.Token(text, x, y, x + 60, y + 36);
    }

    public static void main(String[] args) {
        // 第五人格破譯記錄表格（庫咪截圖四列）+ 計時/剩餘次數/鍵盤干擾，座標版
        List<OcrParser.Token> tokens = new ArrayList<>();
        tokens.add(tok("破譯記錄", 100, 140));
        tokens.add(tok("○", 300, 140));
        tokens.add(tok("△", 370, 140));
        tokens.add(tok("1", 120, 210)); tokens.add(tok("012", 200, 210));
        tokens.add(tok("1", 310, 210)); tokens.add(tok("0", 380, 210));
        tokens.add(tok("2", 120, 280)); tokens.add(tok("345", 200, 280));
        tokens.add(tok("0", 310, 280)); tokens.add(tok("1", 380, 280));
        tokens.add(tok("3", 120, 350)); tokens.add(tok("678", 200, 350));
        tokens.add(tok("0", 310, 350)); tokens.add(tok("1", 380, 350));
        tokens.add(tok("4", 120, 420)); tokens.add(tok("651", 200, 420));
        tokens.add(tok("0", 310, 420)); tokens.add(tok("2", 380, 420));
        // 干擾：倒數計時、剩餘次數、數字鍵盤兩列
        tokens.add(tok("02:31", 900, 560));
        tokens.add(tok("6/10", 1300, 560));
        String[] kb1 = {"0", "1", "2", "3", "4"};
        String[] kb2 = {"5", "6", "7", "8", "9"};
        for (int i = 0; i < 5; i++) {
            tokens.add(tok(kb1[i], 700 + i * 140, 700));
            tokens.add(tok(kb2[i], 700 + i * 140, 790));
        }
        check("第五人格表格座標版", OcrParser.parseTokens(tokens, 3),
                "012:1:0", "345:0:1", "678:0:1", "651:0:2");

        // 同四列，純文字逐行版
        String text = "破譯記錄 ○ △\n1 012 1 0\n2 345 0 1\n3 678 0 1\n4 651 0 2\n"
                + "倒數計時 02:31 剩餘次數 6/10\n0 1 2 3 4\n5 6 7 8 9";
        check("第五人格表格文字版", OcrParser.parse(text, 3),
                "012:1:0", "345:0:1", "678:0:1", "651:0:2");

        // 舊 xAyB 格式仍可用
        check("xAyB 格式", OcrParser.parse("123 → 0A1B\n456 2A0B", 3),
                "123:0:1", "456:2:0");

        // 無序號表格列、序號黏住猜測、O 誤讀為 0
        check("無序號", OcrParser.parse("012 1 0", 3), "012:1:0");
        check("序號黏住", OcrParser.parse("1012 1 0", 3), "012:1:0");
        check("O誤讀", OcrParser.parse("1 O12 1 O", 3), "012:1:0");

        // 不可能回饋（2A1B 三位）與 A+B 超位數不解析
        check("不可能回饋", OcrParser.parse("012 2 1", 3));
        check("超位數", OcrParser.parse("012 2 2", 3));

        // 六位深淵表格
        check("六位表格", OcrParser.parse("1 001234 0 3\n2 574322 0 1", 6),
                "001234:0:3", "574322:0:1");

        // 空與無關文字
        check("空文字", OcrParser.parse("", 3));
        check("無關文字", OcrParser.parse("猜出正確的三位警號 重新開始 規則", 3));

        // 1.0.6 四路聯集：每路漏看不同筆，合併後齊全（庫咪 Discord 深淵實例）
        List<List<Solver.Record>> passes = new ArrayList<>();
        passes.add(java.util.Arrays.asList(
                rec("355787", 0, 3), rec("498579", 1, 2), rec("788671", 2, 0)));
        passes.add(java.util.Arrays.asList(rec("355787", 0, 3), rec("788671", 2, 0)));
        passes.add(java.util.Arrays.asList(
                rec("001234", 0, 1), rec("355787", 0, 3), rec("498579", 1, 2)));
        passes.add(java.util.Arrays.asList(rec("788671", 2, 0)));
        OcrParser.Merged merged = OcrParser.mergePasses(passes);
        check("四路聯集去重", merged.records,
                "355787:0:3", "498579:1:2", "788671:2:0", "001234:0:1");
        if (!merged.conflictGuesses.isEmpty())
            throw new AssertionError("四路聯集不應有衝突 " + merged.conflictGuesses);
        passed++;

        // 衝突有明確多數：只留多數、標記衝突
        List<List<Solver.Record>> conflictMajority = new ArrayList<>();
        conflictMajority.add(java.util.Arrays.asList(rec("498579", 1, 2)));
        conflictMajority.add(java.util.Arrays.asList(rec("498579", 1, 2)));
        conflictMajority.add(java.util.Arrays.asList(rec("498579", 1, 3)));
        OcrParser.Merged cm = OcrParser.mergePasses(conflictMajority);
        check("衝突取多數", cm.records, "498579:1:2");
        if (!cm.conflictGuesses.contains("498579"))
            throw new AssertionError("衝突取多數應標記衝突");
        passed++;

        // 衝突平手：保留全部變體待使用者刪
        List<List<Solver.Record>> conflictTie = new ArrayList<>();
        conflictTie.add(java.util.Arrays.asList(rec("498579", 1, 2)));
        conflictTie.add(java.util.Arrays.asList(rec("498579", 1, 3)));
        OcrParser.Merged ct = OcrParser.mergePasses(conflictTie);
        check("衝突平手全留", ct.records, "498579:1:2", "498579:1:3");
        if (!ct.conflictGuesses.contains("498579"))
            throw new AssertionError("衝突平手應標記衝突");
        passed++;

        System.out.println("全部 " + passed + " 項測試通過");
    }
}
