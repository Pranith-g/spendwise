package com.pranith.spendwise;

public class BillsExpense extends Expense {
    public static final String NAME = "Bills";
    public static final int COLOR = 0xFF14B8A6;

    public BillsExpense(long id, double amount, String note, long timeMillis)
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
