package com.pranith.spendwise;

/** Food is one kind of Expense. (Inheritance) */
public class FoodExpense extends Expense {
    public static final String NAME = "Food";
    public static final int COLOR = 0xFFF97316;

    public FoodExpense(long id, double amount, String note, long timeMillis)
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
