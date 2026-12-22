import com.pranith.spendwise.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/** Laptop tests for the plain Java classes. Exits with an error if any check fails. */
public class LogicTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, Object expected, Object actual) {
        boolean ok = String.valueOf(expected).equals(String.valueOf(actual));
        if (ok) {
            passed++;
        } else {
            failed++;
        }
        System.out.println((ok ? "PASS " : "FAIL ") + name + " -> " + actual);
    }

    private static String error(String text) {
        try {
            ExpenseFactory.parseAmount(text);
            return "accepted";
        } catch (InvalidExpenseException e) {
            return e.getMessage();
        }
    }

    public static void main(String[] args) throws Exception {
        CategoryDetector detector = new CategoryDetector();
        check("pizza is Food", "Food", detector.detect("Pizza with friends"));
        check("bus is Travel", "Travel", detector.detect("bus ticket"));
        check("recharge is Bills", "Bills", detector.detect("mobile recharge"));
        check("shoes is Shopping", "Shopping", detector.detect("new shoes"));
        check("unknown is Other", "Other", detector.detect("gift"));
        check("part of a word is ignored", "Other", detector.detect("business"));

        VoiceParser.Result a = VoiceParser.parse("pizza 200");
        check("voice amount", "200", a.getAmount());
        check("voice note", "pizza", a.getNote());
        VoiceParser.Result b = VoiceParser.parse("spent 1,200 rupees on shoes");
        check("voice amount with comma", "1200", b.getAmount());
        check("voice filler removed", "shoes", b.getNote());
        check("voice without number", "", VoiceParser.parse("coffee").getAmount());

        check("empty amount", "Please enter an amount", error("  "));
        check("letters as amount", "Amount must be a number", error("abc"));
        check("zero amount", "Amount must be more than 0", error("0"));
        check("negative amount", "Amount must be more than 0", error("-5"));
        check("good amount", "accepted", error("45.50"));

        check("no budget", "NOT_SET", new BudgetManager(0, 100).getLevel());
        check("59% is safe", "SAFE", new BudgetManager(1000, 599).getLevel());
        check("60% is warning", "WARNING", new BudgetManager(1000, 600).getLevel());
        check("90% is danger", "DANGER", new BudgetManager(1000, 900).getLevel());
        check("per day", 100.0, new BudgetManager(1000, 100).getDailyAllowance(23, 31));
        check("per day when crossed", 0.0, new BudgetManager(500, 900).getDailyAllowance(10, 30));
        check("month estimate", 3100.0, new BudgetManager(0, 1000).getMonthEndEstimate(10, 31));

        List<Expense> list = new ArrayList<>();
        list.add(ExpenseFactory.create("Food", 1, 100, "tea", 0));
        list.add(ExpenseFactory.create("Travel", 2, 300, "cab", 0));
        list.add(ExpenseFactory.create("Food", 3, 50, "dosa", 0));
        check("factory makes child class", "FoodExpense", list.get(0).getClass().getSimpleName());
        check("total", 450.0, ExpenseStats.total(list));
        Map<String, Double> totals = ExpenseStats.totalsByCategory(list);
        check("biggest category first", "{Travel=300.0, Food=150.0}", totals);

        // Enhanced UPI category keywords
        check("swiggy is Food", "Food", detector.detect("Swiggy Order"));
        check("zepto is Food", "Food", detector.detect("Zepto Groceries"));
        check("irctc is Travel", "Travel", detector.detect("IRCTC Rail"));
        check("bescom is Bills", "Bills", detector.detect("BESCOM Electricity"));
        check("airtel is Bills", "Bills", detector.detect("Airtel Postpaid"));
        check("zudio is Shopping", "Shopping", detector.detect("Zudio Store"));
        check("gift stays Other", "Other", detector.detect("gift"));
        check("mobile recharge stays Bills", "Bills", detector.detect("mobile recharge"));

        // Fixed reference date: 22 Dec 2026
        Calendar refCal = Calendar.getInstance();
        refCal.clear();
        refCal.set(2026, Calendar.DECEMBER, 22, 15, 30, 0);
        long refTime = refCal.getTimeInMillis();

        UpiScreenshotParser upi = new UpiScreenshotParser();

        // PhonePe-style spatial history screenshot (left merchant, right amount)
        List<UpiScreenshotParser.OcrLine> phonePeLines = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Transaction History", 20, 40, 400, 80),
                new UpiScreenshotParser.OcrLine("Available Balance ₹12,500", 20, 100, 450, 130),
                new UpiScreenshotParser.OcrLine("Paid to Swiggy", 20, 200, 260, 235),
                new UpiScreenshotParser.OcrLine("₹249", 540, 202, 650, 236),
                new UpiScreenshotParser.OcrLine("20 Dec 2026 • Debited from", 20, 245, 380, 272),
                new UpiScreenshotParser.OcrLine("Paid to Metro Rail", 20, 320, 280, 355),
                new UpiScreenshotParser.OcrLine("₹60", 560, 322, 650, 356),
                new UpiScreenshotParser.OcrLine("Yesterday • Failed", 20, 365, 300, 392),
                new UpiScreenshotParser.OcrLine("Received from Rahul", 20, 440, 310, 475),
                new UpiScreenshotParser.OcrLine("+₹500", 530, 442, 650, 476),
                new UpiScreenshotParser.OcrLine("18 Dec 2026", 20, 485, 220, 512)
        );
        List<ParsedExpense> phonePe = upi.parseLines(phonePeLines, refTime);
        check("phonepe row count (balance ignored)", 3, phonePe.size());
        check("phonepe row 1 amount", 249.0, phonePe.get(0).getAmount());
        check("phonepe row 1 note", "Swiggy", phonePe.get(0).getNote());
        check("phonepe row 1 category", "Food", phonePe.get(0).getCategory());
        check("phonepe row 1 selected", true, phonePe.get(0).isSelected());
        check("phonepe row 1 date found", true, phonePe.get(0).isDateFound());
        check("phonepe row 2 failed status", ParsedExpense.Status.FAILED, phonePe.get(1).getStatus());
        check("phonepe row 2 unselected", false, phonePe.get(1).isSelected());
        check("phonepe row 3 received status", ParsedExpense.Status.RECEIVED, phonePe.get(2).getStatus());
        check("phonepe row 3 unselected", false, phonePe.get(2).isSelected());

        // Single payment receipt where ₹ symbol was dropped by OCR + UTR present
        String receiptText = "Payment Successful\n"
                + "Paid to Zomato Foods\n"
                + "349.50\n"
                + "19 Dec 2026, 8:15 PM\n"
                + "UPI Ref No: 435612345678\n";
        List<ParsedExpense> receipt = upi.parseText(receiptText, refTime);
        check("receipt count", 1, receipt.size());
        check("receipt amount", 349.5, receipt.get(0).getAmount());
        check("receipt note", "Zomato Foods", receipt.get(0).getNote());
        check("receipt category", "Food", receipt.get(0).getCategory());
        check("receipt ref id", "435612345678", receipt.get(0).getReferenceId());
        check("receipt date found", true, receipt.get(0).isDateFound());

        // Shared plain text receipt
        String sharedText = "Paid Rs. 1,250 to BESCOM Electricity on 15/12/2026 via UPI Ref: 998877665544";
        List<ParsedExpense> shared = upi.parseText(sharedText, refTime);
        check("shared count", 1, shared.size());
        check("shared amount", 1250.0, shared.get(0).getAmount());
        check("shared category", "Bills", shared.get(0).getCategory());
        check("shared ref id", "998877665544", shared.get(0).getReferenceId());

        // Google Pay-style signed amounts + phone number NOT mistaken as amount
        String gpayHistory = "December 2026\n"
                + "Uber India   -₹185\n"
                + "+91 9876543210\n"
                + "21 Dec 2026\n"
                + "Airtel Recharge   -299\n";
        List<ParsedExpense> gpay = upi.parseText(gpayHistory, refTime);
        check("gpay count (phone ignored)", 2, gpay.size());
        check("gpay row 1 amount", 185.0, gpay.get(0).getAmount());
        check("gpay row 1 category", "Travel", gpay.get(0).getCategory());
        check("gpay row 2 amount", 299.0, gpay.get(1).getAmount());
        check("gpay row 2 category", "Bills", gpay.get(1).getCategory());

        // Regression 1: Navi-style history where ML Kit Latin dropped ₹ completely on every row
        List<UpiScreenshotParser.OcrLine> naviDroppedRupee = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Navi UPI", 40, 40, 260, 80),
                new UpiScreenshotParser.OcrLine("December 2026  ₹5,432", 40, 100, 680, 136),
                new UpiScreenshotParser.OcrLine("Flat ₹50 cashback on next order", 40, 150, 560, 182),
                new UpiScreenshotParser.OcrLine("Paid to Swiggy", 40, 220, 310, 256),
                new UpiScreenshotParser.OcrLine("200", 570, 222, 680, 256),
                new UpiScreenshotParser.OcrLine("20 Dec 2026, 4:32 PM", 40, 264, 380, 290),
                new UpiScreenshotParser.OcrLine("Chai Point", 40, 340, 240, 376),
                new UpiScreenshotParser.OcrLine("50", 600, 342, 680, 376),
                new UpiScreenshotParser.OcrLine("19 Dec 2026", 40, 384, 240, 410),
                new UpiScreenshotParser.OcrLine("Amazon Shopping", 40, 460, 340, 496),
                new UpiScreenshotParser.OcrLine("1,250.50", 520, 462, 680, 496),
                new UpiScreenshotParser.OcrLine("18 Dec 2026", 40, 504, 240, 530)
        );
        List<ParsedExpense> navi = upi.parseLines(naviDroppedRupee, refTime);
        check("navi dropped rupee count (totals/promos ignored)", 3, navi.size());
        check("navi row 1 amount", 200.0, navi.get(0).getAmount());
        check("navi row 1 note", "Swiggy", navi.get(0).getNote());
        check("navi row 2 amount", 50.0, navi.get(1).getAmount());
        check("navi row 3 amount", 1250.5, navi.get(2).getAmount());

        // Regression 2: ₹ misread as R, F, €, ?, or detached digit "5 200" / "7 249.00"
        String misreadSymbols = "Paid to Swiggy   5 200\n"
                + "20 Dec 2026\n"
                + "Paid to Zomato   7 249.00\n"
                + "19 Dec 2026\n"
                + "Paid to Metro   R60\n"
                + "18 Dec 2026\n"
                + "Paid to Uber   €180\n";
        List<ParsedExpense> misread = upi.parseText(misreadSymbols, refTime);
        check("misread rupee count", 4, misread.size());
        check("detached 5 200 -> 200 (not 5200)", 200.0, misread.get(0).getAmount());
        check("detached 7 249.00 -> 249.0", 249.0, misread.get(1).getAmount());
        check("R60 -> 60", 60.0, misread.get(2).getAmount());
        check("€180 -> 180", 180.0, misread.get(3).getAmount());

        // Regression 3: Full-page receipt where ₹200 dropped ₹ AND bigger ID/bank numbers exist
        List<UpiScreenshotParser.OcrLine> fullPageReceipt = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Payment Successful", 120, 80, 560, 120),
                new UpiScreenshotParser.OcrLine("Paid to Tea Stall", 140, 150, 520, 185),
                new UpiScreenshotParser.OcrLine("200", 240, 220, 440, 310),
                new UpiScreenshotParser.OcrLine("20 Dec 2026, 5:10 PM", 150, 340, 530, 368),
                new UpiScreenshotParser.OcrLine("HDFC-5432", 150, 410, 390, 438),
                new UpiScreenshotParser.OcrLine("Orders 5123", 150, 460, 380, 488),
                new UpiScreenshotParser.OcrLine("Order ID: 58219", 150, 510, 430, 538),
                new UpiScreenshotParser.OcrLine("58219", 150, 550, 290, 578),
                new UpiScreenshotParser.OcrLine("UPI Ref No: 435612345678", 150, 610, 590, 638)
        );
        List<ParsedExpense> fp = upi.parseLines(fullPageReceipt, refTime);
        check("full-page receipt count", 1, fp.size());
        check("full-page picks hero 200 (not 5432/5123/58219)", 200.0, fp.get(0).getAmount());
        check("full-page ref id kept", "435612345678", fp.get(0).getReferenceId());

        // Regression 4: Uncomma'd 4+ digit amount is NOT truncated to 3 digits
        List<ParsedExpense> fourDigit = upi.parseText("Paid ₹2000 to Rent\nPaid ₹12500 to Laptop", refTime);
        check("four-digit count", 2, fourDigit.size());
        check("₹2000 not truncated", 2000.0, fourDigit.get(0).getAmount());
        check("₹12500 not truncated", 12500.0, fourDigit.get(1).getAmount());

        // Regression 5: False-positive guards ("Transfers 5432", "A/c-5421", "080-5234-1234", promos)
        String noisePage = "Transfers 5432\n"
                + "Orders 5123\n"
                + "Offers 500\n"
                + "HDFC-5432\n"
                + "A/c-5421\n"
                + "080-5234-1234\n"
                + "Get cash loan up to ₹20,00,000\n"
                + "You earned ₹10 cashback\n";
        check("noise page produces 0 transactions", 0, upi.parseText(noisePage, refTime).size());

        // Regression 6: Main amount + cashback on the same row picks main amount & keeps PAID status
        List<ParsedExpense> withCashback = upi.parseText(
                "Paid to Swiggy  ₹200  Cashback ₹10\n20 Dec 2026\n", refTime);
        check("cashback row count", 1, withCashback.size());
        check("cashback row picks 200 not 10", 200.0, withCashback.get(0).getAmount());
        check("cashback row stays PAID", ParsedExpense.Status.PAID, withCashback.get(0).getStatus());

        // Regression 7: Lone ₹ row immediately above numeric row merges cleanly
        List<UpiScreenshotParser.OcrLine> splitRupee = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Payment Successful", 120, 80, 560, 115),
                new UpiScreenshotParser.OcrLine("Paid to Bakery", 120, 140, 460, 175),
                new UpiScreenshotParser.OcrLine("₹", 240, 210, 290, 260),
                new UpiScreenshotParser.OcrLine("200", 280, 300, 440, 370)
        );
        List<ParsedExpense> split = upi.parseLines(splitRupee, refTime);
        check("split rupee count", 1, split.size());
        check("split rupee amount", 200.0, split.get(0).getAmount());

        // Regression 8: Mixed history where 1 row keeps ₹ and 2 rows dropped ₹
        List<UpiScreenshotParser.OcrLine> mixedNavi = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Paid to Swiggy", 40, 120, 310, 156),
                new UpiScreenshotParser.OcrLine("₹200", 540, 122, 680, 156),
                new UpiScreenshotParser.OcrLine("20 Dec 2026", 40, 164, 240, 190),
                new UpiScreenshotParser.OcrLine("Zomato", 40, 240, 220, 276),
                new UpiScreenshotParser.OcrLine("350", 570, 242, 680, 276),
                new UpiScreenshotParser.OcrLine("19 Dec 2026", 40, 284, 240, 310),
                new UpiScreenshotParser.OcrLine("Metro Rail", 40, 360, 250, 396),
                new UpiScreenshotParser.OcrLine("60", 600, 362, 680, 396)
        );
        List<ParsedExpense> mixed = upi.parseLines(mixedNavi, refTime);
        check("mixed navi count", 3, mixed.size());
        check("mixed navi row 1", 200.0, mixed.get(0).getAmount());
        check("mixed navi row 2", 350.0, mixed.get(1).getAmount());
        check("mixed navi row 3", 60.0, mixed.get(2).getAmount());

        // Regression 9: Devanagari OCR rupee glyphs (र, रु., ₨, Devanagari digits ₹२००)
        String devanagariHistory = "Paid to Swiggy   र200\n"
                + "20 Dec 2026\n"
                + "Paid to Zomato   रु. 1,250.50\n"
                + "19 Dec 2026\n"
                + "Paid to Metro   ₨60\n"
                + "18 Dec 2026\n"
                + "Paid to Chai   ₹२००\n"
                + "17 Dec 2026\n"
                + "Paid to Uber   -₹180\n";
        List<ParsedExpense> dev = upi.parseText(devanagariHistory, refTime);
        check("devanagari count", 5, dev.size());
        check("र200 -> 200", 200.0, dev.get(0).getAmount());
        check("रु. 1,250.50 -> 1250.5", 1250.5, dev.get(1).getAmount());
        check("₨60 -> 60", 60.0, dev.get(2).getAmount());
        check("₹२०० -> 200", 200.0, dev.get(3).getAmount());
        check("-₹180 -> 180", 180.0, dev.get(4).getAmount());

        // Regression 10: Real high-value amounts starting with 7 are NOT corrupted
        List<ParsedExpense> realSeven = upi.parseText("Paid to Landlord  ₹7,200\nPaid to Laptop Store  ₹72,000", refTime);
        check("real 7xxx count", 2, realSeven.size());
        check("real ₹7,200 stays 7200", 7200.0, realSeven.get(0).getAmount());
        check("real ₹72,000 stays 72000", 72000.0, realSeven.get(1).getAmount());

        // Regression 11: Detached 7 before various Navi amounts (e.g. "7 200", "7 1,200", "7 50.00")
        String detachedSeven = "Swiggy   7 200\n"
                + "20 Dec 2026\n"
                + "Blinkit   7 1,200\n"
                + "19 Dec 2026\n"
                + "Auto   7 50.00\n";
        List<ParsedExpense> d7 = upi.parseText(detachedSeven, refTime);
        check("detached 7 count", 3, d7.size());
        check("detached 7 200 -> 200", 200.0, d7.get(0).getAmount());
        check("detached 7 1,200 -> 1200", 1200.0, d7.get(1).getAmount());
        check("detached 7 50.00 -> 50", 50.0, d7.get(2).getAmount());

        // Regression 12: Dual ML Kit OCR merger (Latin letters/digits + Devanagari ₹ confirmation)
        List<UpiScreenshotParser.OcrLine> dualLatin = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Paid to Flipkart", 40, 120, 340, 156),
                new UpiScreenshotParser.OcrLine("7342", 540, 122, 680, 156),
                new UpiScreenshotParser.OcrLine("20 Dec 2026", 40, 164, 240, 190),
                new UpiScreenshotParser.OcrLine("Paid to Swiggy", 40, 240, 310, 276),
                new UpiScreenshotParser.OcrLine("7200", 540, 242, 680, 276),
                new UpiScreenshotParser.OcrLine("19 Dec 2026", 40, 284, 240, 310),
                new UpiScreenshotParser.OcrLine("Amazon", 40, 360, 220, 396),
                new UpiScreenshotParser.OcrLine("71,250.50", 490, 362, 680, 396),
                new UpiScreenshotParser.OcrLine("18 Dec 2026", 40, 404, 240, 430),
                new UpiScreenshotParser.OcrLine("Landlord", 40, 480, 240, 516),
                new UpiScreenshotParser.OcrLine("77,200", 520, 482, 680, 516),
                new UpiScreenshotParser.OcrLine("17 Dec 2026", 40, 524, 240, 550),
                new UpiScreenshotParser.OcrLine("Auto", 40, 600, 160, 636),
                new UpiScreenshotParser.OcrLine("7", 560, 602, 588, 636),
                new UpiScreenshotParser.OcrLine("60", 594, 602, 680, 636),
                new UpiScreenshotParser.OcrLine("16 Dec 2026", 40, 644, 240, 670),
                new UpiScreenshotParser.OcrLine("Rahul", 40, 720, 180, 756),
                new UpiScreenshotParser.OcrLine("500", 570, 722, 680, 756)
        );
        List<UpiScreenshotParser.OcrLine> dualDev = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Paid to BMTC", 40, 120, 340, 156),
                new UpiScreenshotParser.OcrLine("₹349", 540, 122, 680, 156),
                new UpiScreenshotParser.OcrLine("₹200", 540, 242, 680, 276),
                new UpiScreenshotParser.OcrLine("र1,250.50", 490, 362, 680, 396),
                new UpiScreenshotParser.OcrLine("₹7,200", 520, 482, 680, 516),
                new UpiScreenshotParser.OcrLine("₹60", 560, 602, 680, 636),
                new UpiScreenshotParser.OcrLine("+₹500", 550, 722, 680, 756),
                new UpiScreenshotParser.OcrLine("₹95", 560, 842, 680, 876) // missed completely by Latin
        );
        List<UpiScreenshotParser.OcrLine> merged = DualOcrMerger.merge(dualLatin, dualDev);
        List<ParsedExpense> dualParsed = upi.parseLines(merged, refTime);
        check("dual merge count (includes Latin-missed row)", 7, dualParsed.size());
        check("dual keeps Flipkart (not BMTC)", "Flipkart", dualParsed.get(0).getNote());
        check("dual keeps 342 (fixes 7342 & avoids 349)", 342.0, dualParsed.get(0).getAmount());
        check("dual fixes 7200 -> 200", 200.0, dualParsed.get(1).getAmount());
        check("dual fixes 71,250.50 + र -> 1250.5", 1250.5, dualParsed.get(2).getAmount());
        check("dual keeps real ₹7,200 (from 77,200)", 7200.0, dualParsed.get(3).getAmount());
        check("dual fixes split 7 + 60 -> 60", 60.0, dualParsed.get(4).getAmount());
        check("dual keeps sign +₹500 -> RECEIVED", ParsedExpense.Status.RECEIVED, dualParsed.get(5).getStatus());
        check("dual keeps Latin-missed ₹95", 95.0, dualParsed.get(6).getAmount());

        // Regression 13: Dual merger leaves already-clean Latin ₹342 untouched even if Devanagari says ₹349
        List<UpiScreenshotParser.OcrLine> cleanLatin = Arrays.asList(
                new UpiScreenshotParser.OcrLine("Flipkart  ₹342", 40, 100, 680, 140)
        );
        List<UpiScreenshotParser.OcrLine> noisyDev = Arrays.asList(
                new UpiScreenshotParser.OcrLine("BMTC  ₹349", 40, 100, 680, 140)
        );
        List<UpiScreenshotParser.OcrLine> cleanMerged = DualOcrMerger.merge(cleanLatin, noisyDev);
        check("dual preserves clean Latin ₹342", "Flipkart  ₹342", cleanMerged.get(0).text);

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }
}
