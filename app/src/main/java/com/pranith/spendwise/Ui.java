package com.pranith.spendwise;

import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

import java.text.NumberFormat;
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
        Calendar start = Calendar.getInstance();
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        Calendar end = (Calendar) start.clone();
        end.add(Calendar.MONTH, 1);
        return database.getBetween(start.getTimeInMillis(), end.getTimeInMillis());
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
