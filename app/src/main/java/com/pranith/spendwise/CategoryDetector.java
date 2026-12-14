package com.pranith.spendwise;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Guesses the category from the words in the note. (Collections: HashMap) */
public class CategoryDetector {
    private final Map<String, String> keywords = new HashMap<>();

    public CategoryDetector() {
        add(FoodExpense.NAME, "food", "pizza", "burger", "coffee", "tea", "chai", "lunch",
                "dinner", "breakfast", "snacks", "snack", "biryani", "dosa", "idli", "juice",
                "canteen", "restaurant", "swiggy", "zomato", "milk", "maggi", "sandwich",
                "samosa", "meals", "water");
        add(TravelExpense.NAME, "travel", "bus", "metro", "auto", "cab", "uber", "ola",
                "rapido", "train", "petrol", "diesel", "fuel", "ticket", "taxi", "flight",
                "parking");
        add(ShoppingExpense.NAME, "shopping", "shirt", "shoes", "clothes", "jeans", "amazon",
                "flipkart", "myntra", "bag", "watch", "headphones", "book", "books",
                "stationery", "pen", "notebook");
        add(BillsExpense.NAME, "bill", "bills", "recharge", "electricity", "rent", "wifi",
                "internet", "fees", "fee", "subscription", "netflix", "spotify", "gas");
    }

    private void add(String category, String... words) {
        for (String word : words) {
            keywords.put(word, category);
        }
    }

    /** Returns the category of the first known word, or "Other" if no word is known. */
    public String detect(String note) {
        if (note == null) {
            return OtherExpense.NAME;
        }
        for (String word : note.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
            String category = keywords.get(word);
            if (category != null) {
                return category;
            }
        }
        return OtherExpense.NAME;
    }
}
