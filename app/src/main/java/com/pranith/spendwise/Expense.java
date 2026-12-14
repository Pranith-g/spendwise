package com.pranith.spendwise;

/**
 * Abstract parent of every expense. (Abstraction)
 * The fields are private and can only be read through getters. (Encapsulation)
 */
public abstract class Expense {
    private final long id;
    private final double amount;
    private final String note;
    private final long timeMillis;

    protected Expense(long id, double amount, String note, long timeMillis)
            throws InvalidExpenseException {
        if (!(amount > 0)) {
            throw new InvalidExpenseException("Amount must be more than 0");
        }
        if (amount > 10_000_000) {
            throw new InvalidExpenseException("Amount is too large");
        }
        this.id = id;
        this.amount = amount;
        this.note = note == null ? "" : note.trim();
        this.timeMillis = timeMillis;
    }

    public long getId() {
        return id;
    }

    public double getAmount() {
        return amount;
    }

    public String getNote() {
        return note;
    }

    public long getTimeMillis() {
        return timeMillis;
    }

    /** Each child class gives its own answer. (Polymorphism) */
    public abstract String getCategory();

    /** Colour used for this category in the list and chart, as 0xAARRGGBB. */
    public abstract int getColor();
}
