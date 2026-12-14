package com.pranith.spendwise;

public class TravelExpense extends Expense {
    public static final String NAME = "Travel";
    public static final int COLOR = 0xFF0EA5E9;

    public TravelExpense(long id, double amount, String note, long timeMillis)
            throws InvalidExpenseException {
        super(id, amount, note, timeMillis);
    }

    @Override
    public String getCategory() {
        return NAME;
    }

    @Override
    public int getColor() {
        return COLOR;
    }
}
