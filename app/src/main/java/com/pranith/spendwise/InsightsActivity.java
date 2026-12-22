package com.pranith.spendwise;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/** Chart, biggest category and month end estimate. */
public class InsightsActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_insights);
        Ui.fitSystemBars(findViewById(R.id.root), findViewById(R.id.header));
        findViewById(R.id.backButton).setOnClickListener(v -> finish());

        Calendar now = Calendar.getInstance();
        int year = getIntent().getIntExtra(ImportExpensesActivity.EXTRA_YEAR, now.get(Calendar.YEAR));
        int month = getIntent().getIntExtra(ImportExpensesActivity.EXTRA_MONTH, now.get(Calendar.MONTH));
        boolean isCurrent = Ui.isCurrentMonth(year, month);

        List<Expense> expenses;
        try (ExpenseDatabase database = new ExpenseDatabase(this)) {
            expenses = Ui.forMonth(database, year, month);
        }
        double total = ExpenseStats.total(expenses);
        Map<String, Double> totals = ExpenseStats.totalsByCategory(expenses);

        List<Double> values = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        LinearLayout legend = findViewById(R.id.legend);
        for (Map.Entry<String, Double> entry : totals.entrySet()) {
            int color = colorOf(expenses, entry.getKey());
            int percent = (int) Math.round(entry.getValue() * 100 / total);
            values.add(entry.getValue());
            colors.add(color);

            View row = getLayoutInflater().inflate(R.layout.item_category, legend, false);
            ((TextView) row.findViewById(R.id.categoryName))
                    .setText(entry.getKey() + "  (" + percent + "%)");
            ((TextView) row.findViewById(R.id.categoryAmount))
                    .setText(Ui.money(entry.getValue()));
            ProgressBar bar = row.findViewById(R.id.categoryBar);
            bar.setProgress(percent);
            bar.setProgressTintList(ColorStateList.valueOf(color));
            legend.addView(row);
        }
        ((ChartView) findViewById(R.id.chart)).setData(values, colors, Ui.money(total));

        TextView biggest = findViewById(R.id.biggestText);
        TextView estimate = findViewById(R.id.estimateText);
        TextView advice = findViewById(R.id.adviceText);
        if (expenses.isEmpty()) {
            biggest.setText("No expenses yet");
            estimate.setText(Ui.money(0));
            advice.setText("Add an expense to see insights.");
            return;
        }

        Map.Entry<String, Double> top = totals.entrySet().iterator().next();
        biggest.setText(top.getKey() + "  " + Ui.money(top.getValue()));

        double budget = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
                .getFloat(MainActivity.KEY_BUDGET, 0);
        if (!isCurrent) {
            ((TextView) findViewById(R.id.estimateLabel))
                    .setText(Ui.monthLabel(year, month) + " total");
            estimate.setText(Ui.money(Math.round(total)));
            if (budget <= 0) {
                advice.setText("Total spent in " + Ui.monthLabel(year, month) + ".");
            } else if (total > budget) {
                advice.setText("Exceeded budget in " + Ui.monthLabel(year, month)
                        + " by " + Ui.money(Math.round(total - budget)) + ".");
            } else {
                advice.setText("Stayed within budget in " + Ui.monthLabel(year, month) + ".");
            }
            return;
        }
        double monthEnd = new BudgetManager(budget, total).getMonthEndEstimate(
                now.get(Calendar.DAY_OF_MONTH), now.getActualMaximum(Calendar.DAY_OF_MONTH));
        estimate.setText(Ui.money(Math.round(monthEnd)));

        if (budget <= 0) {
            advice.setText("Set a budget to compare with this estimate.");
        } else if (monthEnd > budget) {
            advice.setText("At this speed you may cross your budget by "
                    + Ui.money(Math.round(monthEnd - budget)) + ".");
        } else {
            advice.setText("Good. At this speed you stay within your budget.");
        }
    }

    private static int colorOf(List<Expense> expenses, String category) {
        for (Expense expense : expenses) {
            if (expense.getCategory().equals(category)) {
                return expense.getColor();
            }
        }
        return OtherExpense.COLOR;
    }
}
