package com.pranith.spendwise;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Turns each Expense object into one card in the list. */
public class ExpenseAdapter extends BaseAdapter {
    private final Context context;
    private final List<Expense> expenses = new ArrayList<>();
    private final SimpleDateFormat dateFormat = new SimpleDateFormat("d MMM", Locale.ENGLISH);

    public ExpenseAdapter(Context context) {
        this.context = context;
    }

    public void setExpenses(List<Expense> list) {
        expenses.clear();
        expenses.addAll(list);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return expenses.size();
    }

    @Override
    public Expense getItem(int position) {
        return expenses.get(position);
    }

    @Override
    public long getItemId(int position) {
        return expenses.get(position).getId();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View row = convertView != null ? convertView
                : LayoutInflater.from(context).inflate(R.layout.item_expense, parent, false);
        Expense expense = getItem(position);

        TextView badge = row.findViewById(R.id.itemBadge);
        badge.setText(expense.getCategory().substring(0, 1));
        badge.setBackgroundTintList(ColorStateList.valueOf(expense.getColor()));

        String title = expense.getNote().isEmpty() ? expense.getCategory() : expense.getNote();
        ((TextView) row.findViewById(R.id.itemTitle)).setText(title);
        ((TextView) row.findViewById(R.id.itemSubtitle)).setText(
                expense.getCategory() + "  •  "
                        + dateFormat.format(new Date(expense.getTimeMillis())));
        ((TextView) row.findViewById(R.id.itemAmount)).setText(Ui.money(expense.getAmount()));
        return row;
    }
}
