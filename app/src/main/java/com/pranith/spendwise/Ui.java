package com.pranith.spendwise;

import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Small helpers shared by the screens. */
final class Ui {
    private Ui() {
    }

    static String money(double value) {
        NumberFormat format = NumberFormat.getNumberInstance(new Locale("en", "IN"));
        format.setMaximumFractionDigits(value == Math.floor(value) ? 0 : 2);
        format.setMinimumFractionDigits(value == Math.floor(value) ? 0 : 2);
        return "₹" + format.format(value);
    }

    /** All expenses of the current month. */
    static List<Expense> thisMonth(ExpenseDatabase database) {
        Calendar now = Calendar.getInstance();
        return forMonth(database, now.get(Calendar.YEAR), now.get(Calendar.MONTH));
    }

    /** All expenses in the given calendar month (month is 0-based, Calendar.JANUARY == 0). */
    static List<Expense> forMonth(ExpenseDatabase database, int year, int month) {
        Calendar start = Calendar.getInstance();
        start.clear();
        start.set(year, month, 1, 0, 0, 0);
        start.set(Calendar.MILLISECOND, 0);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.MONTH, 1);
        return database.getBetween(start.getTimeInMillis(), end.getTimeInMillis());
    }

    static String monthLabel(int year, int month) {
        Calendar cal = Calendar.getInstance();
        cal.clear();
        cal.set(year, month, 1);
        return new SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(cal.getTime());
    }

    static boolean isCurrentMonth(int year, int month) {
        Calendar now = Calendar.getInstance();
        return now.get(Calendar.YEAR) == year && now.get(Calendar.MONTH) == month;
    }

    static String shortDate(long timeMillis) {
        return new SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(timeMillis);
    }

    /**
     * Keeps the header below the status bar and the screen above the navigation bar
     * and keyboard.
     */
    static void fitSystemBars(View root, View header) {
        final int headerTop = header.getPaddingTop();
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            header.setPadding(header.getPaddingLeft(), headerTop + top,
                    header.getPaddingRight(), header.getPaddingBottom());
            view.setPadding(0, 0, 0, bottom);
            return insets;
        });
    }
}
