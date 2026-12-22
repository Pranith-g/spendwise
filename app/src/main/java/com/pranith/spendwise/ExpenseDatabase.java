package com.pranith.spendwise;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Saves expenses on the phone using SQLite. */
public class ExpenseDatabase extends SQLiteOpenHelper {
    private static final String TABLE = "expenses";
    private static final int DB_VERSION = 2;

    public ExpenseDatabase(Context context) {
        super(context, "spendwise.db", null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " (id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "amount REAL NOT NULL, note TEXT NOT NULL, category TEXT NOT NULL, "
                + "time INTEGER NOT NULL, ref_id TEXT NOT NULL DEFAULT '', "
                + "source TEXT NOT NULL DEFAULT 'manual')");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN ref_id TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN source TEXT NOT NULL DEFAULT 'manual'");
        }
    }

    public void add(Expense expense) {
        add(expense, "", "manual");
    }

    public void add(Expense expense, String refId, String source) {
        ContentValues values = toValues(expense, refId, source);
        getWritableDatabase().insert(TABLE, null, values);
    }

    /** Inserts multiple imported expenses in a single transaction. Returns count saved. */
    public int addAllImported(List<ParsedExpense> items, String source) {
        SQLiteDatabase db = getWritableDatabase();
        int saved = 0;
        db.beginTransaction();
        try {
            for (ParsedExpense item : items) {
                if (!item.isSelected()) {
                    continue;
                }
                try {
                    Expense expense = ExpenseFactory.create(item.getCategory(), 0,
                            item.getAmount(), item.getNote(), item.getTimeMillis());
                    db.insert(TABLE, null, toValues(expense, item.getReferenceId(), source));
                    saved++;
                } catch (InvalidExpenseException e) {
                    android.util.Log.w("SpendWise", "Skipped invalid import: " + e.getMessage());
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return saved;
    }

    /** Returns true if a transaction with the same ref ID or same day + amount + note exists. */
    public boolean isDuplicate(ParsedExpense candidate) {
        SQLiteDatabase db = getReadableDatabase();
        String refId = candidate.getReferenceId();
        if (refId != null && !refId.isEmpty()) {
            try (Cursor cursor = db.query(TABLE, new String[]{"id"},
                    "ref_id = ?", new String[]{refId}, null, null, null, "1")) {
                if (cursor.moveToFirst()) {
                    return true;
                }
            }
        }

        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(candidate.getTimeMillis());
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long startOfDay = cal.getTimeInMillis();
        cal.add(Calendar.DAY_OF_MONTH, 1);
        long endOfDay = cal.getTimeInMillis();

        String normNote = normalizeNote(candidate.getNote());
        try (Cursor cursor = db.query(TABLE, new String[]{"amount", "note"},
                "time >= ? AND time < ? AND ABS(amount - ?) < 0.01",
                new String[]{String.valueOf(startOfDay), String.valueOf(endOfDay),
                        String.valueOf(candidate.getAmount())},
                null, null, null)) {
            while (cursor.moveToNext()) {
                String existingNote = normalizeNote(cursor.getString(1));
                if (existingNote.equals(normNote)
                        || (!existingNote.isEmpty() && !normNote.isEmpty()
                        && (existingNote.contains(normNote) || normNote.contains(existingNote)))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ContentValues toValues(Expense expense, String refId, String source) {
        ContentValues values = new ContentValues();
        values.put("amount", expense.getAmount());
        values.put("note", expense.getNote());
        values.put("category", expense.getCategory());
        values.put("time", expense.getTimeMillis());
        values.put("ref_id", refId == null ? "" : refId);
        values.put("source", source == null ? "manual" : source);
        return values;
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return "";
        }
        return note.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    public void delete(long id) {
        getWritableDatabase().delete(TABLE, "id = ?", new String[]{String.valueOf(id)});
    }

    public void deleteAll() {
        getWritableDatabase().delete(TABLE, null, null);
    }

    /** Expenses with from <= time < to, newest first. */
    public List<Expense> getBetween(long from, long to) {
        List<Expense> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(TABLE,
                new String[]{"id", "amount", "note", "category", "time"},
                "time >= ? AND time < ?",
                new String[]{String.valueOf(from), String.valueOf(to)},
                null, null, "time DESC, id DESC")) {
            while (cursor.moveToNext()) {
                try {
                    result.add(ExpenseFactory.create(cursor.getString(3), cursor.getLong(0),
                            cursor.getDouble(1), cursor.getString(2), cursor.getLong(4)));
                } catch (InvalidExpenseException e) {
                    android.util.Log.w("SpendWise", "Skipped a bad row: " + e.getMessage());
                }
            }
        }
        return result;
    }
}
