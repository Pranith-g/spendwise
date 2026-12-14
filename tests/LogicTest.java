import com.pranith.spendwise.*;

import java.util.ArrayList;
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

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }
}
