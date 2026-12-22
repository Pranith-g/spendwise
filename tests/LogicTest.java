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

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }
}
