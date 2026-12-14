package com.pranith.spendwise;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.List;

/** Home screen: month total, budget bar and the list of expenses. */
public class MainActivity extends Activity {
    static final String PREFS = "spendwise";
    static final String KEY_BUDGET = "budget";

    private ExpenseDatabase database;
    private ExpenseAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Ui.fitSystemBars(findViewById(R.id.root), findViewById(R.id.header));

        database = new ExpenseDatabase(this);
        adapter = new ExpenseAdapter(this);
        ListView list = findViewById(R.id.expenseList);
        list.setAdapter(adapter);
        list.setEmptyView(findViewById(R.id.emptyText));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            confirmDelete(adapter.getItem(position));
            return true;
        });

        findViewById(R.id.addButton).setOnClickListener(v ->
                startActivity(new Intent(this, AddExpenseActivity.class)));
        findViewById(R.id.insightsButton).setOnClickListener(v ->
                startActivity(new Intent(this, InsightsActivity.class)));
        findViewById(R.id.budgetButton).setOnClickListener(v -> askBudget());
        findViewById(R.id.moreButton).setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v);
            menu.getMenu().add(0, 1, 0, R.string.load_sample);
            menu.getMenu().add(0, 2, 1, R.string.clear_all);
            menu.setOnMenuItemClickListener(item -> {
                if (item.getItemId() == 1) {
                    loadSampleData();
                } else {
                    confirmClearAll();
                }
                return true;
            });
            menu.show();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        database.close();
        super.onDestroy();
    }

    private void refresh() {
        List<Expense> expenses = Ui.thisMonth(database);
        adapter.setExpenses(expenses);

        double spent = ExpenseStats.total(expenses);
        BudgetManager manager = new BudgetManager(loadBudget(), spent);
        ((TextView) findViewById(R.id.totalText)).setText(Ui.money(spent));

        ProgressBar bar = findViewById(R.id.budgetBar);
        TextView status = findViewById(R.id.budgetStatus);
        TextView daily = findViewById(R.id.dailyText);
        bar.setProgress(Math.min(100, manager.getPercentUsed()));

        int color;
        switch (manager.getLevel()) {
            case DANGER:
                color = R.color.danger;
                break;
            case WARNING:
                color = R.color.warning;
                break;
            default:
                color = R.color.safe;
                break;
        }
        bar.setProgressTintList(ColorStateList.valueOf(getColor(color)));

        if (manager.getLevel() == BudgetManager.Level.NOT_SET) {
            status.setText(R.string.no_budget);
            daily.setText(R.string.no_budget_hint);
            return;
        }
        status.setText(manager.getPercentUsed() + "% of " + Ui.money(loadBudget()) + " used");
        if (manager.getRemaining() < 0) {
            daily.setText("Over budget by " + Ui.money(-manager.getRemaining()));
        } else {
            Calendar now = Calendar.getInstance();
            double perDay = manager.getDailyAllowance(now.get(Calendar.DAY_OF_MONTH),
                    now.getActualMaximum(Calendar.DAY_OF_MONTH));
            daily.setText("You can spend " + Ui.money(Math.floor(perDay)) + " per day");
        }
    }

    private double loadBudget() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getFloat(KEY_BUDGET, 0);
    }

    private void saveBudget(double budget) {
        SharedPreferences.Editor editor = getSharedPreferences(PREFS, MODE_PRIVATE).edit();
        editor.putFloat(KEY_BUDGET, (float) budget).apply();
    }

    private void askBudget() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("Example: 5000");
        if (loadBudget() > 0) {
            input.setText(String.valueOf((long) loadBudget()));
            input.setSelectAllOnFocus(true);
            input.requestFocus();
        }
        FrameLayout box = new FrameLayout(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, 0, pad, 0);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("Monthly budget")
                .setView(box)
                .setPositiveButton("Save", (dialog, which) -> {
                    try {
                        saveBudget(ExpenseFactory.parseAmount(input.getText().toString()));
                        refresh();
                    } catch (InvalidExpenseException e) {
                        Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDelete(Expense expense) {
        new AlertDialog.Builder(this)
                .setTitle("Delete this expense?")
                .setMessage(expense.getCategory() + "  " + Ui.money(expense.getAmount()))
                .setPositiveButton("Delete", (dialog, which) -> {
                    database.delete(expense.getId());
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmClearAll() {
        new AlertDialog.Builder(this)
                .setTitle("Delete all expenses?")
                .setMessage("This cannot be undone.")
                .setPositiveButton("Delete all", (dialog, which) -> {
                    database.deleteAll();
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Demo entries spread over the days of this month up to today. */
    private void loadSampleData() {
        Object[][] sample = {
                {"Food", 120.0, "Canteen lunch"}, {"Travel", 40.0, "Bus pass"},
                {"Shopping", 650.0, "Notebook and books"}, {"Bills", 299.0, "Mobile recharge"},
                {"Food", 220.0, "Pizza with friends"}, {"Travel", 90.0, "Auto to college"},
                {"Other", 150.0, "Gift"}, {"Food", 60.0, "Coffee"}
        };
        int today = Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
        try {
            for (int i = 0; i < sample.length; i++) {
                Calendar day = Calendar.getInstance();
                day.set(Calendar.DAY_OF_MONTH, Math.max(1, today - (sample.length - 1 - i)));
                database.add(ExpenseFactory.create((String) sample[i][0], 0,
                        (Double) sample[i][1], (String) sample[i][2], day.getTimeInMillis()));
            }
        } catch (InvalidExpenseException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        }
        if (loadBudget() == 0) {
            saveBudget(3000);
        }
        refresh();
    }
}
