package com.pranith.spendwise;

/** Thrown when the user gives an amount that cannot be saved. (Exception handling) */
public class InvalidExpenseException extends Exception {
    public InvalidExpenseException(String message) {
        super(message);
    }
}
