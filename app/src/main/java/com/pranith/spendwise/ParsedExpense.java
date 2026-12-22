package com.pranith.spendwise;

/** A single transaction extracted from a UPI screenshot or shared receipt text. */
public class ParsedExpense {
    public enum Status { PAID, RECEIVED, FAILED, PENDING }

    private final double amount;
    private String note;
    private String category;
    private long timeMillis;
    private final boolean dateFound;
    private final String referenceId;
    private final Status status;
    private boolean duplicate;
    private boolean selected;

    public ParsedExpense(double amount, String note, String category, long timeMillis,
                         boolean dateFound, String referenceId, Status status) {
        this.amount = amount;
        this.note = note == null ? "" : note.trim();
        this.category = category == null || category.isEmpty() ? OtherExpense.NAME : category;
        this.timeMillis = timeMillis;
        this.dateFound = dateFound;
        this.referenceId = referenceId == null ? "" : referenceId.trim();
        this.status = status == null ? Status.PAID : status;
        this.duplicate = false;
        this.selected = this.status == Status.PAID;
    }

    public double getAmount() {
        return amount;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note == null ? "" : note.trim();
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category == null || category.isEmpty() ? OtherExpense.NAME : category;
    }

    public long getTimeMillis() {
        return timeMillis;
    }

    public void setTimeMillis(long timeMillis) {
        this.timeMillis = timeMillis;
    }

    public boolean isDateFound() {
        return dateFound;
    }

    public String getReferenceId() {
        return referenceId;
    }

    public Status getStatus() {
        return status;
    }

    public boolean isExpense() {
        return status == Status.PAID;
    }

    public boolean isDuplicate() {
        return duplicate;
    }

    public void setDuplicate(boolean duplicate) {
        this.duplicate = duplicate;
        if (duplicate) {
            this.selected = false;
        }
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    /** Creates a copy with a modified amount (keeps immutability clean). */
    public ParsedExpense withAmount(double newAmount) {
        ParsedExpense copy = new ParsedExpense(newAmount, note, category, timeMillis,
                dateFound, referenceId, status);
        copy.duplicate = this.duplicate;
        copy.selected = this.selected;
        return copy;
    }
}
