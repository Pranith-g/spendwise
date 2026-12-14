package com.pranith.spendwise;

/** All the budget calculations for one month. */
public class BudgetManager {
    public enum Level { NOT_SET, SAFE, WARNING, DANGER }

    private final double budget;
    private final double spent;

    public BudgetManager(double budget, double spent) {
        this.budget = budget;
        this.spent = spent;
    }

    public int getPercentUsed() {
        return budget <= 0 ? 0 : (int) Math.floor(spent * 100 / budget);
    }

    /** Green below 60%, orange from 60%, red from 90%. */
    public Level getLevel() {
        if (budget <= 0) {
            return Level.NOT_SET;
        }
        int percent = getPercentUsed();
        if (percent >= 90) {
            return Level.DANGER;
        }
        return percent >= 60 ? Level.WARNING : Level.SAFE;
    }

    /** Negative when the budget is crossed. */
    public double getRemaining() {
        return budget - spent;
    }

    /** Money left shared over the days left, counting today. */
    public double getDailyAllowance(int dayOfMonth, int daysInMonth) {
        int daysLeft = Math.max(1, daysInMonth - dayOfMonth + 1);
        return Math.max(0, getRemaining()) / daysLeft;
    }

    /** Guess of the month total: average per day so far x days in the month. */
    public double getMonthEndEstimate(int dayOfMonth, int daysInMonth) {
        return spent / Math.max(1, dayOfMonth) * daysInMonth;
    }
}
