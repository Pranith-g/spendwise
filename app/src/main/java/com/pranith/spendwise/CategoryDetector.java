package com.pranith.spendwise;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Guesses the category from the words in the note. (Collections: HashMap) */
public class CategoryDetector {
    private final Map<String, String> keywords = new HashMap<>();

    public CategoryDetector() {
        add(FoodExpense.NAME, "food", "foods", "pizza", "burger", "coffee", "tea", "chai",
                "lunch", "dinner", "breakfast", "snacks", "snack", "biryani", "dosa", "idli",
                "juice", "canteen", "restaurant", "swiggy", "zomato", "milk", "maggi",
                "sandwich", "samosa", "meals", "water", "cafe", "bakery", "kitchen", "dhaba",
                "sweet", "sweets", "hotel", "tiffin", "mess", "blinkit", "zepto", "instamart",
                "bigbasket", "dominos", "kfc", "mcdonalds", "starbucks", "subway", "lassi",
                "grocery", "groceries", "supermarket", "dmart", "kirana", "vegetable",
                "vegetables", "fruit", "fruits", "paneer", "chicken", "rice");
        add(TravelExpense.NAME, "travel", "bus", "metro", "auto", "cab", "uber", "ola",
                "rapido", "train", "petrol", "diesel", "fuel", "ticket", "taxi", "flight",
                "parking", "irctc", "redbus", "makemytrip", "goibibo", "toll", "fastag",
                "hpcl", "bpcl", "iocl", "indianoil", "petroleum", "indigo", "airindia",
                "yatri", "bmtc", "ksrtc", "tsrtc", "apsrtc", "dmrc", "namma", "ride", "fare");
        add(ShoppingExpense.NAME, "shopping", "shirt", "shoes", "clothes", "jeans", "amazon",
                "flipkart", "myntra", "bag", "watch", "headphones", "book", "books",
                "stationery", "pen", "notebook", "store", "mart", "mall", "fashion", "meesho",
                "ajio", "nykaa", "zudio", "westside", "croma", "electronics", "cloth",
                "clothing", "dress", "decathlon", "ikea", "hardware", "pharmacy", "medical",
                "apollo", "medplus");
        add(BillsExpense.NAME, "bill", "bills", "recharge", "electricity", "rent", "wifi",
                "internet", "fees", "fee", "subscription", "netflix", "spotify", "gas",
                "jio", "airtel", "vodafone", "bsnl", "broadband", "fibernet", "bescom",
                "tsspdcl", "mseb", "tneb", "utility", "emi", "loan", "insurance", "lic",
                "tuition", "college", "school", "hostel", "maintenance", "hotstar",
                "jiohotstar", "prime", "youtube", "cylinder", "indane");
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
