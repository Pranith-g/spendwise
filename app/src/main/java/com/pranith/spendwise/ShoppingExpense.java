package com.pranith.spendwise;

public class ShoppingExpense extends Expense {
    public static final String NAME = "Shopping";
    public static final int COLOR = 0xFFEC4899;

    public ShoppingExpense(long id, double amount, String note, long timeMillis)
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
