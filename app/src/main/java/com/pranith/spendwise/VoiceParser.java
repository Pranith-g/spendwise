package com.pranith.spendwise;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Splits a spoken sentence such as "pizza 200 rupees" into amount and note. */
public final class VoiceParser {
    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*(\\.\\d+)?");
    private static final Pattern FILLER = Pattern.compile(
            "(?i)(₹|\\b(rupees?|rs\\.?|inr|for|on|spent|add|of|paid)\\b)");

    public static final class Result {
        private final String amount;
        private final String note;

        Result(String amount, String note) {
            this.amount = amount;
            this.note = note;
        }

        /** Empty when no number was heard. */
        public String getAmount() {
            return amount;
        }

        public String getNote() {
            return note;
        }
    }

    private VoiceParser() {
    }

    public static Result parse(String spoken) {
        String text = spoken == null ? "" : spoken;
        String amount = "";
        Matcher matcher = NUMBER.matcher(text);
        if (matcher.find()) {
            amount = matcher.group().replace(",", "");
            text = text.substring(0, matcher.start()) + " " + text.substring(matcher.end());
        }
        String note = FILLER.matcher(text).replaceAll(" ").replaceAll("\\s+", " ").trim();
        return new Result(amount, note);
    }
}
