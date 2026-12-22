package com.pranith.spendwise;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts UPI transactions (amount, merchant/note, date, status, ref ID)
 * from OCR lines of PhonePe, Google Pay, Paytm, BHIM screenshots or shared text.
 * Pure Java so it can be unit-tested without Android.
 */
public class UpiScreenshotParser {

    /** A line of OCR text with its bounding box in image coordinates. */
    public static final class OcrLine {
        public final String text;
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public OcrLine(String text, int left, int top, int right, int bottom) {
            this.text = text == null ? "" : normalizeOcrText(text.trim());
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public int height() {
            return Math.max(1, bottom - top);
        }

        public float centerY() {
            return (top + bottom) / 2f;
        }
    }

    // Explicit currency prefix: ₹250, -₹1,200.50, Rs. 40, INR 999, र200, रु 200
    // Uses word-boundary lookbehind for rs/inr so words like "Orders 5123" or "Transfers 5432" never match.
    // Requires comma groups (+) or trailing (?!\d) so 4+ digit amounts like "₹2000" are never truncated to "200".
    private static final Pattern CURRENCY_AMOUNT = Pattern.compile(
            "(?i)([+\\-\u2212])?[\\s\\u00A0]*(?:₹|₨|रु\\.?|र|(?<![A-Za-z])(?:rs\\.?|inr)(?![A-Za-z]))[\\s\\u00A0]*"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)(?!\\d)");

    // Signed amount without currency symbol (e.g. "- 150.00", "+ 500").
    // Lookbehind rejects "HDFC-5432", "UPI-5123", "A/c-5421", "2026-12-22", "080-5234-1234", etc.
    private static final Pattern SIGNED_AMOUNT = Pattern.compile(
            "(?<![A-Za-z0-9/])([+\\-\u2212])[\\s\\u00A0]*"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)"
                    + "(?!\\d)(?![\\s\\u00A0]*[-/])"
                    + "(?![\\s\\u00A0]*(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)\\b)",
            Pattern.CASE_INSENSITIVE);

    // OCR often turns ₹ into र, रु, R, F, f, t, €, £, ¥, §, ƒ, or ? before an amount.
    private static final Pattern LOOSE_RUPEE_PREFIX = Pattern.compile(
            "(?:^|[\\s\\u00A0])([+\\-\u2212])?[\\s\\u00A0]*[₹₨र€£¥§ƒFfRt?][\\s\\u00A0]*"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)"
                    + "(?!\\d)(?=[\\s\\u00A0]*(?:$|(?:paid|received|sent|debited|credited|failed|pending|completed|success|successful|declined|cancelled|canceled|refund|cashback)\\b))",
            Pattern.CASE_INSENSITIVE);

    // OCR sometimes turns ₹ into a detached single glyph digit (5, 7, 2, 3) with a space before the real amount
    // (e.g. "Paid to Swiggy  5 200" or "Zomato  - 7 249.00"). A real number like 5,200 never has a space after 5.
    private static final Pattern DETACHED_RUPEE_DIGIT = Pattern.compile(
            "(?:^|[\\s\\u00A0])([+\\-\u2212])?[\\s\\u00A0]*[2357][\\s\\u00A0]+"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d{2,}(?:\\.\\d{1,2})?|\\d+\\.\\d{1,2})"
                    + "(?!\\d)(?=[\\s\\u00A0]*(?:$|(?:paid|received|sent|debited|credited|failed|pending|completed|success|successful|declined|cancelled|canceled)\\b))",
            Pattern.CASE_INSENSITIVE);

    // Standalone currency symbol left on its own OCR row (e.g. big ₹ glyph slightly offset from the number)
    private static final Pattern LONE_CURRENCY_SYMBOL = Pattern.compile(
            "(?i)^([+\\-\u2212])?[\\s\\u00A0]*(?:₹|₨|रु\\.?|र|rs\\.?|inr)[\\s\\u00A0]*$");

    // Standalone number line on single payment receipt (e.g. "250", "1,200.00")
    private static final Pattern STANDALONE_NUMBER = Pattern.compile(
            "^([+\\-\u2212])?[\\s\\u00A0]*(?:₹|₨|रु\\.?|र|rs\\.?|inr)?[\\s\\u00A0]*"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)[\\s\\u00A0]*$",
            Pattern.CASE_INSENSITIVE);

    // Clean unsigned amount for right-column spatial fallback when OCR drops ₹ completely
    private static final Pattern RIGHT_COLUMN_AMOUNT = Pattern.compile(
            "^[\\s\\u00A0]*(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d{1,6}(?:\\.\\d{1,2})?)[\\s\\u00A0]*$");

    // Non-amount trailing unit (reject "50%", "200 coins", "5 km", etc.)
    private static final Pattern NON_AMOUNT_SUFFIX = Pattern.compile(
            "(?i)^[\\s\\u00A0]*(?:%|coins?|pts?|points?|kms?|m|kgs?|g|ml|l|mins?|hrs?|secs?|days?|months?|yrs?|years?|x)\\b");

    // Non-amount label immediately preceding a number (reject "Ref - 5432", "HDFC - 5432", "A/c - 5421", etc.)
    // Uses \b and plural "points" / "reward point" so merchants like "Chai Point  50" are NOT rejected.
    private static final Pattern NON_AMOUNT_PREFIX = Pattern.compile(
            "(?i)\\b(?:ref(?:erence)?|utr|txn|transaction|order|invoice|inv|id|no\\.?|num(?:ber)?|"
                    + "a/?c|account|ending|card|bank|ifsc|code|pin|otp|call|tel|mob(?:ile)?|"
                    + "phone|ph|upi|vpa|flat|room|floor|plot|sector|block|lane|road|unit|"
                    + "hdfc|sbi|icici|axis|kotak|bob|pnb|canara|idfc|indus|federal|yes\\s*bank|"
                    + "paytm\\s*payments|navi\\s*coins?|coins|reward(?:\\s*points?)?|points|pts?|qty|item|version)"
                    + "[\\s\\u00A0:#\\-]*$");

    // Non-amount ID/metadata line (skip when looking for amounts, but keep for ref ID extraction)
    private static final Pattern ID_METADATA_LINE = Pattern.compile(
            "(?i).*(?:\\butr\\b|upi\\s*(?:ref|transaction|txn)\\s*(?:no\\.?|id)?|"
                    + "reference\\s*(?:no\\.?|id)?|(?:transaction|txn|order|invoice|navi|google|phonepe|paytm)\\s*(?:no\\.?|id)\\b|"
                    + "\\bifsc\\b|account\\s*(?:no\\.?|number|ending)|a/?c\\s*(?:no\\.?|number|ending)|"
                    + "masked\\s*account|ending\\s*(?:with|in)\\s*\\d).*");

    // Cashback / promo context right next to an amount on a row that may also contain the real amount
    private static final Pattern PROMO_CONTEXT = Pattern.compile(
            "(?i)\\b(?:cashback|reward(?:s)?|earned|won|bonus|coins?|off|discount|save|saved|up\\s*to|flat|limit|balance|bal)\\b");

    // Date patterns
    private static final Pattern DATE_DMY_TEXT = Pattern.compile(
            "(?i)\\b(\\d{1,2})\\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[,\\s]*(\\d{4}|\\d{2})?");
    private static final Pattern DATE_MDY_TEXT = Pattern.compile(
            "(?i)\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\s+(\\d{1,2})(?:[,\\s]+(\\d{4}))?");
    private static final Pattern DATE_NUMERIC = Pattern.compile(
            "\\b(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4}|\\d{2})\\b");
    private static final Pattern DATE_MONTH_YEAR_HEADER = Pattern.compile(
            "(?i)^(january|february|march|april|may|june|july|august|september|october|november|december)\\s+(\\d{4})$");
    private static final Pattern TIME_PATTERN = Pattern.compile(
            "(?i)\\b(\\d{1,2}):(\\d{2})\\s*(am|pm)?\\b");

    // UPI reference / UTR / transaction ID (covers PhonePe, GPay, Paytm, Navi, BHIM)
    private static final Pattern REF_PATTERN = Pattern.compile(
            "(?i)(?:utr|upi\\s*(?:ref|transaction|txn)?\\s*(?:no\\.?|id)?|ref(?:erence)?\\s*(?:no\\.?|id)?|"
                    + "(?:navi|google|phonepe|paytm|transaction|txn)\\s*id)\\s*[:#\\-]?\\s*([A-Za-z0-9]{10,24})");

    // Lines to ignore as transaction rows (UI chrome, balances, summaries, promos, month totals)
    private static final Pattern IGNORE_LINE = Pattern.compile(
            "(?i).*(available\\s*bal|closing\\s*bal|opening\\s*bal|account\\s*balance|total\\s*spent|"
                    + "total\\s*paid|total\\s*debits?|total\\s*credits?|total\\s*received|total\\s*[:₹\\-]|"
                    + "you\\s+spent|you\\s+paid|spent\\s+this\\s+month|net\\s+spent|this\\s+month\\s*[:₹]|"
                    + "wallet\\s*balance|check\\s*balance|upi\\s*lite|"
                    + "transaction\\s*history|payment\\s*history|download\\s*statement|"
                    + "view\\s*statement|search\\s*by|no\\s*transactions|cashback\\s*(?:earned|received|won|of|summary)|"
                    + "rewards?\\s*(?:earned|received|won|of|coins?)|you\\s+(?:earned|won|got|saved)\\s*₹|"
                    + "navi\\s*coins?|loan\\s*up\\s*to|up\\s*to\\s*[₹r]|earn\\s+up\\s+to|win\\s+up\\s+to|"
                    + "save\\s+up\\s+to|flat\\s*₹\\s*\\d+\\s*(?:cashback|off|discount)|"
                    + "assured\\s+cashback|get\\s+cash\\s+loan|health\\s+insurance|mutual\\s+funds?|"
                    + "digital\\s+gold|refer\\s*(?:and|&)\\s*earn|invite\\s+friends|"
                    + "spending\\s*limit|monthly\\s*limit|available\\s*limit|credit\\s*limit|"
                    + "balance\\s*[:₹]|₹.*\\s+balance|bank\\s+balance).*");

    // Month + Year header line that may also carry a monthly summary total (e.g. "December 2026  ₹5,432")
    private static final Pattern MONTH_YEAR_WITH_TOTAL = Pattern.compile(
            "(?i)^(?:january|february|march|april|may|june|july|august|september|october|november|december|"
                    + "jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)\\s+\\d{4}\\s+.*");

    private static final Pattern NOISE_ONLY_LINE = Pattern.compile(
            "(?i)^(paid|received|sent|completed|successful|success|failed|pending|declined|"
                    + "cancelled|canceled|history|filters?|categories|months?|search|back|"
                    + "share|pay\\s*again|repeat|view\\s*details?|done|receipt|home|stores|"
                    + "wealth|insurance|alerts?|debited\\s*from|credited\\s*to|upi|bhim|"
                    + "google\\s*pay|gpay|phonepe|paytm|navi|navi\\s*upi|navi\\s*pay|"
                    + "super\\.money|cred|amazon\\s*pay|passbook|my\\s*passbook|"
                    + "powered\\s*by|sent\\s*securely|"
                    + "transfer\\s*details|transaction\\s*details|paid\\s*using|paid\\s*via|"
                    + "banking\\s*name|upi\\s*id|to|from|notes?|split\\s*expense|"
                    + "need\\s*help\\??|contact\\s*support|report\\s*issue|done|ok|close|"
                    + "send\\s*again|view\\s*receipt|check\\s*receipt|get\\s*help|"
                    + "having\\s*issues\\??|transactions?|all\\s*transactions|payments|"
                    + "status|amount|date|time|category|categories|months|money\\s*transfer|"
                    + "recent\\s*transactions|more|less|see\\s*all|view\\s*all|show\\s*more|"
                    + "sent\\s*to|paid\\s*to|received\\s*from|money\\s*sent|money\\s*received)$");

    private static final Pattern RECEIVED_HINT = Pattern.compile(
            "(?i)\\b(received\\s*from|received|credited\\s*to|credited|money\\s*received|refund|cashback|deposit(?:ed)?)\\b");
    private static final Pattern FAILED_HINT = Pattern.compile(
            "(?i)\\b(failed|declined|cancelled|canceled|unsuccessful|expired|not\\s*completed|timed\\s*out)\\b");
    private static final Pattern PENDING_HINT = Pattern.compile(
            "(?i)\\b(pending|processing|in\\s*progress|awaiting)\\b");
    private static final Pattern RECEIPT_HINT = Pattern.compile(
            "(?i)\\b(payment\\s*successful|transaction\\s*successful|paid\\s*successfully|"
                    + "money\\s*sent|sent\\s*successfully|completed|utr|upi\\s*transaction\\s*id|"
                    + "upi\\s*ref|transaction\\s*id|transfer\\s*details|debited\\s*from)\\b");

    private static final Pattern MERCHANT_PREFIX = Pattern.compile(
            "(?i)^(?:paid\\s+to|sent\\s+to|money\\s+sent\\s+to|payment\\s+to|transfer\\s+to|"
                    + "received\\s+from|paid\\s+via|paid\\s+using|paid|to|from)\\s*[:\\-]?\\s*");
    private static final Pattern TRAILING_NOISE = Pattern.compile(
            "(?i)\\s*(?:debited\\s+from.*|credited\\s+to.*|upi\\s+ref.*|utr.*|"
                    + "pay\\s+again|view\\s+details?|completed|successful|success|"
                    + "failed|pending|declined|cancelled|canceled|transaction\\s+id.*|"
                    + "sent\\s+using.*|paid\\s+by.*)$");

    private static final Pattern UPI_ID_PATTERN = Pattern.compile("[A-Za-z0-9._\\-]+@[A-Za-z0-9.\\-]+");
    private static final Pattern MASKED_ACCOUNT = Pattern.compile("(?i)(?:xx+|\\*{2,}|•{2,})\\s*\\d{3,6}");
    private static final Pattern PHONE_ONLY = Pattern.compile("^(?:\\+?91[\\s\\-]?)?[6-9]\\d{4}[\\s\\-]?\\d{5}$");
    private static final Pattern PHONE_DIGITS = Pattern.compile("^[+\\s\\d\\-()]{10,}$");

    private static final Map<String, Integer> MONTHS = new HashMap<>();

    static {
        MONTHS.put("jan", Calendar.JANUARY);
        MONTHS.put("feb", Calendar.FEBRUARY);
        MONTHS.put("mar", Calendar.MARCH);
        MONTHS.put("apr", Calendar.APRIL);
        MONTHS.put("may", Calendar.MAY);
        MONTHS.put("jun", Calendar.JUNE);
        MONTHS.put("jul", Calendar.JULY);
        MONTHS.put("aug", Calendar.AUGUST);
        MONTHS.put("sep", Calendar.SEPTEMBER);
        MONTHS.put("sept", Calendar.SEPTEMBER);
        MONTHS.put("oct", Calendar.OCTOBER);
        MONTHS.put("nov", Calendar.NOVEMBER);
        MONTHS.put("dec", Calendar.DECEMBER);
    }

    private final CategoryDetector detector = new CategoryDetector();

    /** Convenience overload using current system time as reference. */
    public List<ParsedExpense> parseLines(List<OcrLine> lines) {
        return parseLines(lines, System.currentTimeMillis());
    }

    /** Parses OCR lines with bounding boxes, merging left/right text on the same visual row. */
    public List<ParsedExpense> parseLines(List<OcrLine> lines, long referenceTimeMillis) {
        if (lines == null || lines.isEmpty()) {
            return new ArrayList<>();
        }
        List<RowInfo> rowInfos = groupIntoRowInfos(lines);
        return parseRowInfos(rowInfos, referenceTimeMillis);
    }

    /** Parses plain text (e.g. from Share Sheet text/plain or tests). */
    public List<ParsedExpense> parseText(String rawText) {
        return parseText(rawText, System.currentTimeMillis());
    }

    public List<ParsedExpense> parseText(String rawText, long referenceTimeMillis) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new ArrayList<>();
        }
        List<RowInfo> rowInfos = new ArrayList<>();
        for (String line : rawText.split("\\r?\\n")) {
            String trimmed = normalizeOcrText(line.trim());
            if (!trimmed.isEmpty()) {
                rowInfos.add(new RowInfo(trimmed, Collections.emptyList(), 0, 0, 0, 0, 0));
            }
        }
        return parseRowInfos(rowInfos, referenceTimeMillis);
    }

    /** Merges OCR lines that share the same vertical band into left-to-right visual rows. */
    static List<String> groupIntoRows(List<OcrLine> rawLines) {
        List<RowInfo> infos = groupIntoRowInfos(rawLines);
        List<String> rows = new ArrayList<>(infos.size());
        for (RowInfo info : infos) {
            rows.add(info.text);
        }
        return rows;
    }

    static List<RowInfo> groupIntoRowInfos(List<OcrLine> rawLines) {
        List<OcrLine> lines = new ArrayList<>();
        for (OcrLine line : rawLines) {
            if (line != null && !line.text.isEmpty()) {
                lines.add(line);
            }
        }
        if (lines.isEmpty()) {
            return new ArrayList<>();
        }

        // Compute median line height for dynamic vertical grouping tolerance
        List<Integer> heights = new ArrayList<>();
        for (OcrLine l : lines) {
            heights.add(l.height());
        }
        Collections.sort(heights);
        int medianHeight = heights.get(heights.size() / 2);
        float yTolerance = Math.max(10f, medianHeight * 0.58f);

        lines.sort(Comparator.comparingDouble(OcrLine::centerY).thenComparingInt(l -> l.left));

        List<List<OcrLine>> bands = new ArrayList<>();
        for (OcrLine line : lines) {
            boolean placed = false;
            if (!bands.isEmpty()) {
                List<OcrLine> lastBand = bands.get(bands.size() - 1);
                float bandCenter = averageCenterY(lastBand);
                float firstCenter = lastBand.get(0).centerY();
                if (Math.abs(line.centerY() - bandCenter) <= yTolerance
                        && Math.abs(line.centerY() - firstCenter) <= yTolerance * 1.15f) {
                    lastBand.add(line);
                    placed = true;
                }
            }
            if (!placed) {
                List<OcrLine> newBand = new ArrayList<>();
                newBand.add(line);
                bands.add(newBand);
            }
        }

        List<RowInfo> rows = new ArrayList<>();
        for (List<OcrLine> band : bands) {
            band.sort(Comparator.comparingInt(l -> l.left));
            StringBuilder sb = new StringBuilder();
            int maxHeight = 0;
            int minLeft = Integer.MAX_VALUE;
            int maxRight = Integer.MIN_VALUE;
            int minTop = Integer.MAX_VALUE;
            int maxBottom = Integer.MIN_VALUE;
            for (OcrLine l : band) {
                if (sb.length() > 0) {
                    sb.append("  ");
                }
                sb.append(l.text);
                maxHeight = Math.max(maxHeight, l.height());
                minLeft = Math.min(minLeft, l.left);
                maxRight = Math.max(maxRight, l.right);
                minTop = Math.min(minTop, l.top);
                maxBottom = Math.max(maxBottom, l.bottom);
            }
            rows.add(new RowInfo(sb.toString().trim(), band, maxHeight,
                    minLeft, maxRight, minTop, maxBottom));
        }
        return rows;
    }

    private static float averageCenterY(List<OcrLine> band) {
        float sum = 0;
        for (OcrLine l : band) {
            sum += l.centerY();
        }
        return sum / band.size();
    }

    /** Joins any lone currency-symbol row (e.g. "₹") with the numeric row immediately below it. */
    private static List<RowInfo> mergeLoneCurrencyRows(List<RowInfo> input) {
        List<RowInfo> merged = new ArrayList<>(input.size());
        for (int i = 0; i < input.size(); i++) {
            RowInfo curr = input.get(i);
            if (i + 1 < input.size() && LONE_CURRENCY_SYMBOL.matcher(curr.text).matches()) {
                RowInfo next = input.get(i + 1);
                if (next.text.matches("^[\\s\\u00A0]*\\d[\\d,\\.]*.*$")) {
                    List<OcrLine> combinedLines = new ArrayList<>(curr.lines);
                    combinedLines.addAll(next.lines);
                    merged.add(new RowInfo(curr.text + " " + next.text, combinedLines,
                            Math.max(curr.maxHeight, next.maxHeight),
                            Math.min(curr.left, next.left),
                            Math.max(curr.right, next.right),
                            Math.min(curr.top, next.top),
                            Math.max(curr.bottom, next.bottom)));
                    i++;
                    continue;
                }
            }
            merged.add(curr);
        }
        return merged;
    }

    private List<ParsedExpense> parseRowInfos(List<RowInfo> rawInfos, long referenceTimeMillis) {
        List<RowInfo> infos = mergeLoneCurrencyRows(rawInfos);
        List<String> rows = new ArrayList<>(infos.size());
        int maxRight = 0;
        List<Integer> heights = new ArrayList<>();
        for (RowInfo info : infos) {
            rows.add(info.text);
            if (info.right > maxRight) {
                maxRight = info.right;
            }
            if (info.maxHeight > 0) {
                heights.add(info.maxHeight);
            }
        }
        int medianHeight = 0;
        if (!heights.isEmpty()) {
            Collections.sort(heights);
            medianHeight = heights.get(heights.size() / 2);
        }

        List<AmountMatch> amountRows = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i);
            if (shouldIgnoreForAmount(row)) {
                continue;
            }
            AmountMatch match = findExplicitAmount(row);
            if (match != null) {
                amountRows.add(new AmountMatch(i, match.amount, match.sign, match.start, match.end));
            }
        }

        // Spatial right-column fallback: if OCR dropped ₹ on history rows (common in Navi/PhonePe/GPay),
        // detect clean unsigned amounts aligned in the right column when paired with merchant/date text.
        if (maxRight > 0) {
            List<AmountMatch> spatial = findRightColumnAmounts(infos, amountRows, maxRight, referenceTimeMillis);
            if (amountRows.size() + spatial.size() >= 2 && spatial.size() >= 1) {
                // Only merge if there are 2+ right-column hits (clear history list) OR
                // an existing explicit hit plus a non-receipt right-column row with merchant text on left.
                boolean merge = spatial.size() >= 2 || hasLeftTextOnAll(infos, spatial);
                if (merge) {
                    amountRows.addAll(spatial);
                    amountRows.sort(Comparator.comparingInt(a -> a.rowIndex));
                }
            }
        }

        // If 2+ amounts, parse as a multi-row transaction history screen.
        if (amountRows.size() >= 2) {
            return parseHistory(rows, amountRows, referenceTimeMillis);
        }

        // If 1 explicit amount, check if it looks like a single receipt OR a 1-row history screenshot.
        if (amountRows.size() == 1) {
            ParsedExpense single = parseSingleReceipt(rows, amountRows.get(0), referenceTimeMillis);
            if (single != null) {
                return Collections.singletonList(single);
            }
        }

        // Fallback: single payment receipt where ₹ was missed by OCR (big standalone number).
        String fullText = joinRows(rows);
        if (RECEIPT_HINT.matcher(fullText).find()) {
            AmountMatch standalone = findBestStandaloneAmount(infos, medianHeight, referenceTimeMillis);
            if (standalone != null) {
                ParsedExpense single = parseSingleReceipt(rows, standalone, referenceTimeMillis);
                if (single != null) {
                    return Collections.singletonList(single);
                }
            }
        }

        return new ArrayList<>();
    }

    private static boolean hasLeftTextOnAll(List<RowInfo> infos, List<AmountMatch> matches) {
        for (AmountMatch m : matches) {
            RowInfo info = infos.get(m.rowIndex);
            if (info.lines.size() < 2) {
                return false;
            }
        }
        return !matches.isEmpty();
    }

    private List<AmountMatch> findRightColumnAmounts(List<RowInfo> infos,
                                                     List<AmountMatch> existing,
                                                     int maxRight,
                                                     long referenceTimeMillis) {
        List<AmountMatch> found = new ArrayList<>();
        for (int i = 0; i < infos.size(); i++) {
            if (containsRowIndex(existing, i)) {
                continue;
            }
            RowInfo info = infos.get(i);
            if (info.lines.isEmpty()) {
                continue;
            }
            String rowText = info.text;
            if (shouldIgnoreForAmount(rowText)
                    || ID_METADATA_LINE.matcher(rowText).matches()
                    || parseDate(rowText, referenceTimeMillis) != null
                    || TIME_PATTERN.matcher(rowText).matches()
                    || MASKED_ACCOUNT.matcher(rowText).find()) {
                continue;
            }
            // Rightmost OCR box on this row
            OcrLine last = info.lines.get(info.lines.size() - 1);
            if (last.left < maxRight * 0.55f || last.right < maxRight * 0.72f) {
                continue;
            }
            Matcher m = RIGHT_COLUMN_AMOUNT.matcher(last.text);
            if (!m.matches()) {
                continue;
            }
            String rawNum = m.group(1).replace(",", "");
            double val = parsePositiveAmount(rawNum);
            if (!isReasonableAmount(val)) {
                continue;
            }
            // Skip tiny bare integers (icon/badge noise) and 4-digit years without decimals
            if (!rawNum.contains(".") && (val < 10 || (val >= 2020 && val <= 2035))) {
                continue;
            }
            // Skip 7+ digit bare integers (likely UTR/order/phone fragment)
            if (!rawNum.contains(".") && rawNum.length() >= 7) {
                continue;
            }
            // Must have merchant/label text either on the left of the same row or immediately above/below
            String leftPart = rowText.substring(0, Math.max(0, rowText.lastIndexOf(last.text))).trim();
            if (!leftPart.isEmpty()) {
                if (NON_AMOUNT_PREFIX.matcher(leftPart).find()
                        || NOISE_ONLY_LINE.matcher(leftPart).matches()) {
                    continue;
                }
            } else {
                boolean hasAdjacentContext = (i > 0 && !shouldIgnoreForAmount(infos.get(i - 1).text)
                        && !NOISE_ONLY_LINE.matcher(infos.get(i - 1).text.trim()).matches())
                        || (i + 1 < infos.size() && (parseDate(infos.get(i + 1).text, referenceTimeMillis) != null
                        || hasStatusOrBankHint(infos.get(i + 1).text)));
                if (!hasAdjacentContext) {
                    continue;
                }
            }

            int start = Math.max(0, rowText.lastIndexOf(last.text));
            int end = start + last.text.length();
            found.add(new AmountMatch(i, val, "", start, end));
        }
        return found;
    }

    private static boolean containsRowIndex(List<AmountMatch> list, int rowIndex) {
        for (AmountMatch m : list) {
            if (m.rowIndex == rowIndex) {
                return true;
            }
        }
        return false;
    }

    private List<ParsedExpense> parseHistory(List<String> rows, List<AmountMatch> amountRows,
                                             long referenceTimeMillis) {
        List<ParsedExpense> results = new ArrayList<>();
        long activeSectionDate = 0;

        int previousRowIndex = -1;
        for (int k = 0; k < amountRows.size(); k++) {
            AmountMatch current = amountRows.get(k);
            int nextAmountRowIndex = (k + 1 < amountRows.size())
                    ? amountRows.get(k + 1).rowIndex : rows.size();

            // Scan lines between the previous item and this item for section date headers
            for (int s = Math.max(0, previousRowIndex + 1); s < current.rowIndex; s++) {
                Long headerDate = parseDate(rows.get(s), referenceTimeMillis);
                if (headerDate != null) {
                    activeSectionDate = headerDate;
                }
            }

            String row = rows.get(current.rowIndex);
            String rowWithoutAmount = removeRange(row, current.start, current.end).trim();

            // Gather context lines right after this row (stop before next transaction's merchant line)
            StringBuilder context = new StringBuilder(row);
            Long rowDate = parseDate(rowWithoutAmount, referenceTimeMillis);
            String refId = extractRefId(row);

            int lookAheadLimit = Math.min(rows.size(), Math.min(nextAmountRowIndex, current.rowIndex + 3));
            for (int j = current.rowIndex + 1; j < lookAheadLimit; j++) {
                String nextRow = rows.get(j);
                if (shouldIgnoreLine(nextRow)) {
                    continue;
                }
                // Stop if this line looks like the header for the NEXT month/day group
                if (DATE_MONTH_YEAR_HEADER.matcher(nextRow.trim()).matches()) {
                    break;
                }
                // If this line belongs solely to the next merchant (no date/status/ref/bank info), stop
                boolean hasDate = parseDate(nextRow, referenceTimeMillis) != null;
                boolean hasStatus = hasStatusOrBankHint(nextRow);
                boolean hasRef = !extractRefId(nextRow).isEmpty();
                if (!hasDate && !hasStatus && !hasRef && j == nextAmountRowIndex - 1
                        && current.rowIndex + 1 < nextAmountRowIndex) {
                    break;
                }
                context.append(" ").append(nextRow);
                if (rowDate == null && hasDate) {
                    rowDate = parseDate(nextRow, referenceTimeMillis);
                }
                if (refId.isEmpty() && hasRef) {
                    refId = extractRefId(nextRow);
                }
            }

            // Pick merchant/note: prefer text on the same row; fallback to line immediately above
            String note = cleanNote(rowWithoutAmount);
            if (isGenericNote(note) && current.rowIndex > 0) {
                int aboveIdx = current.rowIndex - 1;
                if (aboveIdx != previousRowIndex) {
                    String above = rows.get(aboveIdx);
                    if (!shouldIgnoreLine(above) && parseDate(above, referenceTimeMillis) == null
                            && !DATE_MONTH_YEAR_HEADER.matcher(above.trim()).matches()
                            && !NOISE_ONLY_LINE.matcher(above.trim()).matches()) {
                        String aboveClean = cleanNote(above);
                        if (!isGenericNote(aboveClean)) {
                            note = aboveClean;
                        }
                    }
                }
            }

            boolean dateFound = rowDate != null || activeSectionDate > 0;
            long timeMillis = rowDate != null ? rowDate
                    : (activeSectionDate > 0 ? activeSectionDate : referenceTimeMillis);

            // Apply time of day if found near this row
            timeMillis = applyTimeIfFound(context.toString(), timeMillis);

            ParsedExpense.Status status = detectStatus(current.sign, context.toString());
            String category = detector.detect(note + " " + rowWithoutAmount);

            results.add(new ParsedExpense(current.amount, note, category, timeMillis,
                    dateFound, refId, status));
            previousRowIndex = current.rowIndex;
        }
        return results;
    }

    private ParsedExpense parseSingleReceipt(List<String> rows, AmountMatch amountMatch,
                                             long referenceTimeMillis) {
        String fullText = joinRows(rows);
        Long date = null;
        String refId = "";
        String note = "";

        // 1. Try merchant on the same row as the amount (if present and meaningful)
        String sameRowWithoutAmount = removeRange(rows.get(amountMatch.rowIndex),
                amountMatch.start, amountMatch.end).trim();
        String sameRowNote = cleanNote(sameRowWithoutAmount);
        if (!isGenericNote(sameRowNote)) {
            note = sameRowNote;
        }

        // 2. Scan all rows for explicit "Paid to / To / Sent to" merchant, date, and ref ID
        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i);
            if (refId.isEmpty()) {
                refId = extractRefId(row);
            }
            if (date == null) {
                date = parseDate(row, referenceTimeMillis);
            }
            if (isGenericNote(note)) {
                String lower = row.toLowerCase(Locale.ROOT).trim();
                if (lower.matches("^(paid\\s+to|sent\\s+to|payment\\s+to|money\\s+sent\\s+to|received\\s+from|to|from)\\s*[:\\-]?$")) {
                    // Merchant is on the next usable line
                    if (i + 1 < rows.size()) {
                        String candidate = cleanNote(rows.get(i + 1));
                        if (!isGenericNote(candidate)) {
                            note = candidate;
                        }
                    }
                } else if (lower.startsWith("paid to ") || lower.startsWith("sent to ")
                        || lower.startsWith("payment to ") || lower.startsWith("money sent to ")
                        || lower.startsWith("received from ") || lower.startsWith("to: ")
                        || lower.startsWith("to - ") || lower.startsWith("from: ")) {
                    String candidate = cleanNote(row);
                    if (!isGenericNote(candidate)) {
                        note = candidate;
                    }
                }
            }
        }

        // 3. Fallback: pick first clean non-noise line near the top or right before/after amount
        if (isGenericNote(note)) {
            for (String row : rows) {
                if (shouldIgnoreLine(row)) {
                    continue;
                }
                String trimmed = row.trim();
                if (trimmed.equals(rows.get(amountMatch.rowIndex).trim())) {
                    continue;
                }
                if (NOISE_ONLY_LINE.matcher(trimmed).matches()
                        || parseDate(trimmed, referenceTimeMillis) != null
                        || TIME_PATTERN.matcher(trimmed).matches()
                        || UPI_ID_PATTERN.matcher(trimmed).matches()
                        || MASKED_ACCOUNT.matcher(trimmed).find()
                        || PHONE_ONLY.matcher(trimmed).matches()
                        || !extractRefId(trimmed).isEmpty()
                        || hasStatusOrBankHint(trimmed)
                        || trimmed.length() < 2) {
                    continue;
                }
                String candidate = cleanNote(trimmed);
                if (!isGenericNote(candidate)) {
                    note = candidate;
                    break;
                }
            }
        }

        boolean dateFound = date != null;
        long timeMillis = dateFound ? date : referenceTimeMillis;
        timeMillis = applyTimeIfFound(fullText, timeMillis);

        ParsedExpense.Status status = detectStatus(amountMatch.sign, fullText);
        String category = detector.detect(note + " " + fullText);

        return new ParsedExpense(amountMatch.amount, note, category, timeMillis,
                dateFound, refId, status);
    }

    private AmountMatch findExplicitAmount(String row) {
        // 1. Explicit currency symbol/prefix (₹, ₨, Rs., INR). If multiple exist on the same row
        //    (e.g. "Paid to Swiggy  ₹200  Cashback ₹10"), prefer the non-promo / signed / larger main amount.
        AmountMatch bestCurrency = null;
        int bestScore = Integer.MIN_VALUE;
        Matcher m = CURRENCY_AMOUNT.matcher(row);
        while (m.find()) {
            String after = row.substring(m.end());
            if (NON_AMOUNT_SUFFIX.matcher(after).find()) {
                continue;
            }
            double val = parsePositiveAmount(m.group(2));
            if (!isReasonableAmount(val)) {
                continue;
            }
            String sign = normalizeSign(m.group(1));
            int score = 10;
            String beforeCtx = row.substring(Math.max(0, m.start() - 16), m.start());
            String afterImmediate = row.substring(m.end(), Math.min(row.length(), m.end() + 14));
            boolean isPromo = PROMO_CONTEXT.matcher(beforeCtx).find()
                    || afterImmediate.matches("(?i)^[\\s\\u00A0]*(?:cashback|reward(?:s)?|bonus|coins?|off|discount)\\b.*");
            if (isPromo) {
                score -= 25;
            }
            if ("-".equals(sign) || "+".equals(sign)) {
                score += 6;
            }
            if (!isPromo && (m.end() == row.length() || after.trim().isEmpty())) {
                score += 4;
            }
            if (score > bestScore || (score == bestScore && bestCurrency != null && val > bestCurrency.amount)) {
                bestScore = score;
                bestCurrency = new AmountMatch(-1, val, sign, m.start(), m.end());
            }
        }
        if (bestCurrency != null) {
            return bestCurrency;
        }

        // 2. Signed number without ₹ (e.g. "-150.00" or "+ 200")
        if (ID_METADATA_LINE.matcher(row).matches()) {
            return null;
        }
        Matcher s = SIGNED_AMOUNT.matcher(row);
        while (s.find()) {
            String rawNum = s.group(2).replace(",", "");
            String beforeMatch = row.substring(0, s.start());
            String afterMatch = row.substring(s.end());
            // Skip "+91 9876543210" / "+91-..." phone numbers
            if ("+".equals(normalizeSign(s.group(1))) && "91".equals(rawNum)
                    && afterMatch.trim().matches("^[\\-\\s]?\\d{5,}.*")) {
                continue;
            }
            if (rawNum.startsWith("91") && rawNum.length() >= 10) {
                continue;
            }
            if (rawNum.length() >= 8 && !rawNum.contains(".")) {
                continue;
            }
            if (NON_AMOUNT_PREFIX.matcher(beforeMatch).find()
                    || NON_AMOUNT_SUFFIX.matcher(afterMatch).find()) {
                continue;
            }
            if (MASKED_ACCOUNT.matcher(row).find()) {
                continue;
            }
            double val = parsePositiveAmount(rawNum);
            if (!isReasonableAmount(val)) {
                continue;
            }
            // Skip bare 4-digit years like "-2026"
            if (!rawNum.contains(".") && val >= 2020 && val <= 2035) {
                continue;
            }
            return new AmountMatch(-1, val, normalizeSign(s.group(1)), s.start(), s.end());
        }

        // 3. OCR ₹ -> R/F/f/t/€/£/¥/§/ƒ/? quirk
        Matcher l = LOOSE_RUPEE_PREFIX.matcher(row);
        if (l.find()) {
            String beforeMatch = row.substring(0, l.start());
            if (!NON_AMOUNT_PREFIX.matcher(beforeMatch).find()) {
                double val = parsePositiveAmount(l.group(2));
                if (isReasonableAmount(val)) {
                    return new AmountMatch(-1, val, normalizeSign(l.group(1)), l.start(), l.end());
                }
            }
        }

        // 4. OCR ₹ -> detached single digit [2357] + whitespace before amount (e.g. "Swiggy  5 200")
        Matcher d = DETACHED_RUPEE_DIGIT.matcher(row);
        if (d.find()) {
            String beforeMatch = row.substring(0, d.start());
            String rawNum = d.group(2).replace(",", "");
            if (!NON_AMOUNT_PREFIX.matcher(beforeMatch).find()
                    && !MASKED_ACCOUNT.matcher(row).find()) {
                double val = parsePositiveAmount(rawNum);
                if (isReasonableAmount(val)
                        && (rawNum.contains(".") || !(val >= 2020 && val <= 2035))) {
                    return new AmountMatch(-1, val, normalizeSign(d.group(1)), d.start(), d.end());
                }
            }
        }
        return null;
    }

    private AmountMatch findBestStandaloneAmount(List<RowInfo> infos, int medianHeight,
                                                 long referenceTimeMillis) {
        AmountMatch best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < infos.size(); i++) {
            RowInfo info = infos.get(i);
            String row = info.text.trim();
            if (shouldIgnoreForAmount(row)
                    || ID_METADATA_LINE.matcher(row).matches()
                    || TIME_PATTERN.matcher(row).matches()
                    || (PHONE_ONLY.matcher(row).matches() && row.length() >= 10)
                    || MASKED_ACCOUNT.matcher(row).find()) {
                continue;
            }
            if (parseDate(row, referenceTimeMillis) != null) {
                continue;
            }
            // Skip lone numbers immediately following a ref/order/account/bank label line
            if (i > 0) {
                String prev = infos.get(i - 1).text.trim();
                if (ID_METADATA_LINE.matcher(prev).matches()
                        || NON_AMOUNT_PREFIX.matcher(prev).find()) {
                    continue;
                }
            }
            Matcher m = STANDALONE_NUMBER.matcher(row);
            if (!m.matches()) {
                continue;
            }
            String raw = m.group(2).replace(",", "");
            double val = parsePositiveAmount(raw);
            if (!isReasonableAmount(val)) {
                continue;
            }
            // Avoid picking lone years like 2025 / 2026
            if (!raw.contains(".") && val >= 2020 && val <= 2035 && infos.size() > 2) {
                continue;
            }
            // Score candidate by visual prominence and receipt context — NEVER by largest numeric value!
            int score = 0;
            if (medianHeight > 0 && info.maxHeight >= medianHeight * 1.35f) {
                score += 100 + Math.round((info.maxHeight / (float) medianHeight) * 20f);
            }
            if (raw.contains(".")) {
                score += 20;
            }
            if (!raw.contains(".") && raw.length() >= 6) {
                score -= 50; // likely PIN/order/ID fragment rather than a payment amount
            }
            if (i > 0) {
                String prevLower = infos.get(i - 1).text.toLowerCase(Locale.ROOT);
                if (prevLower.contains("paid to") || prevLower.contains("received from")
                        || prevLower.contains("payment successful") || prevLower.contains("sent to")
                        || prevLower.contains("amount") || prevLower.contains("completed")) {
                    score += 30;
                }
            }
            if (i + 1 < infos.size()) {
                String nextLower = infos.get(i + 1).text.toLowerCase(Locale.ROOT);
                if (nextLower.contains("payment successful") || nextLower.contains("completed")
                        || parseDate(infos.get(i + 1).text, referenceTimeMillis) != null) {
                    score += 20;
                }
            }
            if (i <= infos.size() / 2) {
                score += 5; // receipt hero amount sits in the top half
            }
            if (best == null || score > bestScore) {
                bestScore = score;
                best = new AmountMatch(i, val, normalizeSign(m.group(1)), 0, row.length());
            }
        }
        return best;
    }

    private static boolean isReasonableAmount(double val) {
        return val > 0 && val <= 10_000_000 && !Double.isNaN(val) && !Double.isInfinite(val);
    }

    private static String normalizeOcrText(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0966' && c <= '\u096F') {
                if (sb == null) {
                    sb = new StringBuilder(text);
                }
                sb.setCharAt(i, (char) ('0' + (c - '\u0966')));
            } else if (c == '\u20A8') { // legacy ₨
                if (sb == null) {
                    sb = new StringBuilder(text);
                }
                sb.setCharAt(i, '₹');
            }
        }
        return sb != null ? sb.toString() : text;
    }

    private static double parsePositiveAmount(String text) {
        try {
            return Double.parseDouble(text.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String normalizeSign(String sign) {
        if (sign == null) {
            return "";
        }
        if (sign.equals("\u2212")) {
            return "-";
        }
        return sign;
    }

    private static boolean shouldIgnoreLine(String row) {
        if (row == null || row.trim().isEmpty()) {
            return true;
        }
        String trimmed = row.trim();
        if (IGNORE_LINE.matcher(trimmed).matches()) {
            return true;
        }
        if (DATE_MONTH_YEAR_HEADER.matcher(trimmed).matches()) {
            return true;
        }
        if (MONTH_YEAR_WITH_TOTAL.matcher(trimmed).matches()
                && !trimmed.matches("(?i).*\\b(paid|sent|received|to|from)\\b.*")) {
            return true;
        }
        if (PHONE_ONLY.matcher(trimmed).matches()
                || (PHONE_DIGITS.matcher(trimmed).matches() && !trimmed.contains("₹"))) {
            return true;
        }
        return false;
    }

    /** Stricter check used only when extracting amounts (keeps UTR/account lines available for metadata). */
    private static boolean shouldIgnoreForAmount(String row) {
        if (shouldIgnoreLine(row)) {
            return true;
        }
        // Single-line SMS/shared receipts may include both "Rs. 1,250" and "UPI Ref: 9988..." on one line.
        return ID_METADATA_LINE.matcher(row.trim()).matches()
                && !CURRENCY_AMOUNT.matcher(row).find();
    }

    private static boolean hasStatusOrBankHint(String line) {
        String lower = line.toLowerCase(Locale.ROOT);
        return lower.contains("debited") || lower.contains("credited")
                || lower.contains("failed") || lower.contains("pending")
                || lower.contains("received") || lower.contains("declined")
                || lower.contains("cancelled") || lower.contains("canceled")
                || lower.contains("refund") || lower.contains("successful")
                || lower.contains("completed") || lower.contains("processing")
                || lower.contains("upi ref") || lower.contains("utr")
                || lower.contains("bank") || lower.contains("paid using")
                || lower.contains("paid via") || lower.contains("a/c")
                || lower.contains("account");
    }

    private static ParsedExpense.Status detectStatus(String sign, String context) {
        if (FAILED_HINT.matcher(context).find()) {
            return ParsedExpense.Status.FAILED;
        }
        if (PENDING_HINT.matcher(context).find()) {
            return ParsedExpense.Status.PENDING;
        }
        if ("-".equals(sign)) {
            return ParsedExpense.Status.PAID;
        }
        if ("+".equals(sign)) {
            return ParsedExpense.Status.RECEIVED;
        }
        // Don't let "Cashback ₹10" on a "Paid to Swiggy" row flip the expense into RECEIVED
        String lower = context.toLowerCase(Locale.ROOT);
        boolean hasDebitHint = lower.contains("paid to") || lower.contains("sent to")
                || lower.contains("debited from") || lower.contains("money sent");
        if (!hasDebitHint && RECEIVED_HINT.matcher(context).find()) {
            return ParsedExpense.Status.RECEIVED;
        }
        return ParsedExpense.Status.PAID;
    }

    private static String extractRefId(String text) {
        Matcher m = REF_PATTERN.matcher(text);
        if (m.find()) {
            return m.group(1);
        }
        return "";
    }

    /** Parses Indian UPI date formats relative to referenceTimeMillis, or null if none found. */
    static Long parseDate(String text, long referenceTimeMillis) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Calendar ref = Calendar.getInstance();
        ref.setTimeInMillis(referenceTimeMillis);
        String lower = text.toLowerCase(Locale.ROOT);

        if (lower.matches(".*\\btoday\\b.*")) {
            return startOfDay(ref.get(Calendar.YEAR), ref.get(Calendar.MONTH),
                    ref.get(Calendar.DAY_OF_MONTH));
        }
        if (lower.matches(".*\\byesterday\\b.*")) {
            Calendar y = (Calendar) ref.clone();
            y.add(Calendar.DAY_OF_MONTH, -1);
            return startOfDay(y.get(Calendar.YEAR), y.get(Calendar.MONTH),
                    y.get(Calendar.DAY_OF_MONTH));
        }

        Matcher dmy = DATE_DMY_TEXT.matcher(text);
        if (dmy.find()) {
            int day = Integer.parseInt(dmy.group(1));
            Integer month = monthFromName(dmy.group(2));
            if (month != null && day >= 1 && day <= 31) {
                int year = resolveYear(dmy.group(3), month, day, ref);
                return startOfDay(year, month, day);
            }
        }

        Matcher mdy = DATE_MDY_TEXT.matcher(text);
        if (mdy.find()) {
            Integer month = monthFromName(mdy.group(1));
            int day = Integer.parseInt(mdy.group(2));
            if (month != null && day >= 1 && day <= 31) {
                int year = resolveYear(mdy.group(3), month, day, ref);
                return startOfDay(year, month, day);
            }
        }

        Matcher num = DATE_NUMERIC.matcher(text);
        if (num.find()) {
            int day = Integer.parseInt(num.group(1));
            int monthOneBased = Integer.parseInt(num.group(2));
            int year = Integer.parseInt(num.group(3));
            if (year < 100) {
                year += 2000;
            }
            if (monthOneBased >= 1 && monthOneBased <= 12 && day >= 1 && day <= 31
                    && year >= 2015 && year <= 2035) {
                return startOfDay(year, monthOneBased - 1, day);
            }
        }

        // Month + Year header (e.g. "December 2026") -> 1st of that month
        Matcher my = DATE_MONTH_YEAR_HEADER.matcher(text.trim());
        if (my.matches()) {
            Integer month = monthFromName(my.group(1));
            int year = Integer.parseInt(my.group(2));
            if (month != null && year >= 2015 && year <= 2035) {
                return startOfDay(year, month, 1);
            }
        }

        return null;
    }

    private static Integer monthFromName(String name) {
        if (name == null || name.length() < 3) {
            return null;
        }
        return MONTHS.get(name.toLowerCase(Locale.ROOT).substring(0, 3));
    }

    private static int resolveYear(String yearText, int month, int day, Calendar ref) {
        if (yearText != null && !yearText.isEmpty()) {
            int y = Integer.parseInt(yearText);
            return y < 100 ? y + 2000 : y;
        }
        int year = ref.get(Calendar.YEAR);
        Calendar candidate = Calendar.getInstance();
        candidate.set(year, month, day, 0, 0, 0);
        candidate.set(Calendar.MILLISECOND, 0);
        // If inferred date is more than 2 days ahead of today, it likely belongs to last year.
        long twoDaysMillis = 2L * 24 * 60 * 60 * 1000;
        if (candidate.getTimeInMillis() > ref.getTimeInMillis() + twoDaysMillis) {
            year -= 1;
        }
        return year;
    }

    private static long startOfDay(int year, int month, int day) {
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.YEAR, year);
        cal.set(Calendar.MONTH, month);
        cal.set(Calendar.DAY_OF_MONTH, Math.min(day, cal.getActualMaximum(Calendar.DAY_OF_MONTH)));
        cal.set(Calendar.HOUR_OF_DAY, 12);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    private static long applyTimeIfFound(String text, long baseMillis) {
        Matcher m = TIME_PATTERN.matcher(text);
        if (!m.find()) {
            return baseMillis;
        }
        int hour = Integer.parseInt(m.group(1));
        int minute = Integer.parseInt(m.group(2));
        String ampm = m.group(3);
        if (minute > 59 || hour > 23) {
            return baseMillis;
        }
        if (ampm != null) {
            if (ampm.equalsIgnoreCase("pm") && hour < 12) {
                hour += 12;
            } else if (ampm.equalsIgnoreCase("am") && hour == 12) {
                hour = 0;
            }
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(baseMillis);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    static String cleanNote(String raw) {
        if (raw == null) {
            return "UPI payment";
        }
        String text = raw;
        text = DATE_DMY_TEXT.matcher(text).replaceAll(" ");
        text = DATE_MDY_TEXT.matcher(text).replaceAll(" ");
        text = DATE_NUMERIC.matcher(text).replaceAll(" ");
        text = TIME_PATTERN.matcher(text).replaceAll(" ");
        text = REF_PATTERN.matcher(text).replaceAll(" ");
        text = MASKED_ACCOUNT.matcher(text).replaceAll(" ");
        text = UPI_ID_PATTERN.matcher(text).replaceAll(" ");
        text = text.replaceAll("(?i)\\b(today|yesterday|on|at|via)\\b", " ");
        text = text.replaceAll("[•|·>‹›→]+", " ");
        text = text.replaceAll("\\s+", " ").trim();
        text = MERCHANT_PREFIX.matcher(text).replaceFirst("").trim();
        text = TRAILING_NOISE.matcher(text).replaceFirst("").trim();
        text = text.replaceAll("^[,\\-.:;\\s]+|[,\\-.:;\\s]+$", "").trim();

        if (text.length() > 40) {
            text = text.substring(0, 40).trim();
        }
        return text.isEmpty() ? "UPI payment" : text;
    }

    private static boolean isGenericNote(String note) {
        if (note == null || note.trim().isEmpty()) {
            return true;
        }
        String lower = note.trim().toLowerCase(Locale.ROOT);
        return lower.equals("upi payment") || lower.length() < 2
                || NOISE_ONLY_LINE.matcher(lower).matches()
                || lower.matches("^[\\d\\s.,+\\-\u2212]+$");
    }

    private static String removeRange(String text, int start, int end) {
        int s = Math.max(0, Math.min(start, text.length()));
        int e = Math.max(s, Math.min(end, text.length()));
        return text.substring(0, s) + " " + text.substring(e);
    }

    private static String joinRows(List<String> rows) {
        StringBuilder sb = new StringBuilder();
        for (String row : rows) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(row);
        }
        return sb.toString();
    }

    static final class RowInfo {
        final String text;
        final List<OcrLine> lines;
        final int maxHeight;
        final int left;
        final int right;
        final int top;
        final int bottom;

        RowInfo(String text, List<OcrLine> lines, int maxHeight,
                int left, int right, int top, int bottom) {
            this.text = text;
            this.lines = lines;
            this.maxHeight = maxHeight;
            this.left = left;
            this.right = right;
            this.top = top;
            this.bottom = bottom;
        }
    }

    private static final class AmountMatch {
        final int rowIndex;
        final double amount;
        final String sign;
        final int start;
        final int end;

        AmountMatch(int rowIndex, double amount, String sign, int start, int end) {
            this.rowIndex = rowIndex;
            this.amount = amount;
            this.sign = sign;
            this.start = start;
            this.end = end;
        }
    }
}
