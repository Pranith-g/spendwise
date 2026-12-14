package com.pranith.spendwise;

public class OtherExpense extends Expense {
    public static final String NAME = "Other";
    public static final int COLOR = 0xFF8B5CF6;

    public OtherExpense(long id, double amount, String note, long timeMillis)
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
