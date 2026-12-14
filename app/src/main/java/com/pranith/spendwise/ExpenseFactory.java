package com.pranith.spendwise;

/** Creates the correct child object for a category name. */
public final class ExpenseFactory {
    public static final String[] CATEGORIES = {
            FoodExpense.NAME, TravelExpense.NAME, ShoppingExpense.NAME,
            BillsExpense.NAME, OtherExpense.NAME
    };

    private ExpenseFactory() {
    }

    public static Expense create(String category, long id, double amount, String note,
                                 long timeMillis) throws InvalidExpenseException {
        switch (category) {
            case FoodExpense.NAME:
                return new FoodExpense(id, amount, note, timeMillis);
            case TravelExpense.NAME:
                return new TravelExpense(id, amount, note, timeMillis);
            case ShoppingExpense.NAME:
                return new ShoppingExpense(id, amount, note, timeMillis);
            case BillsExpense.NAME:
                return new BillsExpense(id, amount, note, timeMillis);
            default:
                return new OtherExpense(id, amount, note, timeMillis);
        }
    }

    /** Turns typed text into a number, or explains what is wrong. */
    public static double parseAmount(String text) throws InvalidExpenseException {
        if (text == null || text.trim().isEmpty()) {
            throw new InvalidExpenseException("Please enter an amount");
        }
        try {
            double value = Double.parseDouble(text.trim().replace(",", ""));
            if (!(value > 0) || Double.isInfinite(value)) {
                throw new InvalidExpenseException("Amount must be more than 0");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new InvalidExpenseException("Amount must be a number");
        }
    }
}
