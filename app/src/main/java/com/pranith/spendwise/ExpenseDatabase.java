package com.pranith.spendwise;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Saves expenses on the phone using SQLite. */
public class ExpenseDatabase extends SQLiteOpenHelper {
    private static final String TABLE = "expenses";

    public ExpenseDatabase(Context context) {
        super(context, "spendwise.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " (id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "amount REAL NOT NULL, note TEXT NOT NULL, category TEXT NOT NULL, "
                + "time INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE);
        onCreate(db);
    }

    public void add(Expense expense) {
        ContentValues values = new ContentValues();
        values.put("amount", expense.getAmount());
        values.put("note", expense.getNote());
        values.put("category", expense.getCategory());
        values.put("time", expense.getTimeMillis());
        getWritableDatabase().insert(TABLE, null, values);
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
