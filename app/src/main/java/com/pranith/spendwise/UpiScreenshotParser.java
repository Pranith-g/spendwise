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
            this.text = text == null ? "" : text.trim();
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

    // Explicit currency prefix: ₹250, -₹1,200.50, Rs. 40, INR 999
    private static final Pattern CURRENCY_AMOUNT = Pattern.compile(
            "(?i)([+\\-\u2212])?\\s*(?:₹|rs\\.?|inr)\\s*(\\d{1,3}(?:,\\d{2,3})*(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)");

    // Signed amount without currency symbol (e.g. "- 150.00", "+ 500"). Avoids "+91..." phone numbers.
    private static final Pattern SIGNED_AMOUNT = Pattern.compile(
            "([+\\-\u2212])\\s*(\\d{1,3}(?:,\\d{2,3})*(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)(?!\\d)");

    // OCR sometimes turns ₹ into "R" or "7" or "?" before a clean amount on the right side of a row.
    private static final Pattern LOOSE_RUPEE_PREFIX = Pattern.compile(
            "(?:^|\\s)[+\\-\u2212]?\\s*[F\u20B9]\\s*(\\d{1,3}(?:,\\d{2,3})*(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)$");

    // Standalone number line on single payment receipt (e.g. "250", "1,200.00")
    private static final Pattern STANDALONE_NUMBER = Pattern.compile(
            "^([+\\-\u2212])?\\s*(?:₹|rs\\.?|inr)?\\s*(\\d{1,3}(?:,\\d{2,3})*(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)\\s*$",
            Pattern.CASE_INSENSITIVE);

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

    // UPI reference / UTR / transaction ID
    private static final Pattern REF_PATTERN = Pattern.compile(
            "(?i)(?:utr|upi\\s*(?:ref|transaction|txn)?\\s*(?:no\\.?|id)?|ref(?:erence)?\\s*(?:no\\.?|id)?|transaction\\s*id|txn\\s*id)\\s*[:#\\-]?\\s*([A-Za-z0-9]{10,24})");

    // Lines to ignore as transaction rows (UI chrome, balances, summaries)
    private static final Pattern IGNORE_LINE = Pattern.compile(
            "(?i).*(available\\s*bal|closing\\s*bal|account\\s*balance|total\\s*spent|"
                    + "total\\s*paid|wallet\\s*balance|check\\s*balance|upi\\s*lite|"
                    + "transaction\\s*history|payment\\s*history|download\\s*statement|"
                    + "view\\s*statement|search\\s*by|no\\s*transactions|cashback\\s*earned|"
                    + "rewards\\s*earned|spending\\s*limit|monthly\\s*limit|balance\\s*[:₹]|"
                    + "₹.*\\s+balance|bank\\s+balance).*");

    private static final Pattern NOISE_ONLY_LINE = Pattern.compile(
            "(?i)^(paid|received|sent|completed|successful|success|failed|pending|declined|"
                    + "cancelled|canceled|history|filters?|categories|months?|search|back|"
                    + "share|pay\\s*again|repeat|view\\s*details?|done|receipt|home|stores|"
                    + "wealth|insurance|alerts?|debited\\s*from|credited\\s*to|upi|bhim|"
                    + "google\\s*pay|gpay|phonepe|paytm|powered\\s*by|sent\\s*securely|"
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
        List<String> rows = groupIntoRows(lines);
        return parseRows(rows, referenceTimeMillis);
    }

    /** Parses plain text (e.g. from Share Sheet text/plain or tests). */
    public List<ParsedExpense> parseText(String rawText) {
        return parseText(rawText, System.currentTimeMillis());
    }

    public List<ParsedExpense> parseText(String rawText, long referenceTimeMillis) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new ArrayList<>();
        }
        List<String> rows = new ArrayList<>();
        for (String line : rawText.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                rows.add(trimmed);
            }
        }
        return parseRows(rows, referenceTimeMillis);
    }

    /** Merges OCR lines that share the same vertical band into left-to-right visual rows. */
    static List<String> groupIntoRows(List<OcrLine> rawLines) {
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
        float yTolerance = Math.max(12f, medianHeight * 0.65f);

        lines.sort(Comparator.comparingDouble(OcrLine::centerY).thenComparingInt(l -> l.left));

        List<List<OcrLine>> bands = new ArrayList<>();
        for (OcrLine line : lines) {
            boolean placed = false;
            if (!bands.isEmpty()) {
                List<OcrLine> lastBand = bands.get(bands.size() - 1);
                float bandCenter = averageCenterY(lastBand);
                if (Math.abs(line.centerY() - bandCenter) <= yTolerance) {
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

        List<String> rows = new ArrayList<>();
        for (List<OcrLine> band : bands) {
            band.sort(Comparator.comparingInt(l -> l.left));
            StringBuilder sb = new StringBuilder();
            for (OcrLine l : band) {
                if (sb.length() > 0) {
                    sb.append("  ");
                }
                sb.append(l.text);
            }
            rows.add(sb.toString().trim());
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

    private List<ParsedExpense> parseRows(List<String> rows, long referenceTimeMillis) {
        List<AmountMatch> amountRows = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i);
            if (shouldIgnoreLine(row)) {
                continue;
            }
            AmountMatch match = findExplicitAmount(row);
            if (match != null) {
                amountRows.add(new AmountMatch(i, match.amount, match.sign, match.start, match.end));
            }
        }

        // If 2+ explicit amounts, parse as a multi-row transaction history screen.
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
            AmountMatch standalone = findBestStandaloneAmount(rows, referenceTimeMillis);
            if (standalone != null) {
                ParsedExpense single = parseSingleReceipt(rows, standalone, referenceTimeMillis);
                if (single != null) {
                    return Collections.singletonList(single);
                }
            }
        }

        return new ArrayList<>();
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
        Matcher m = CURRENCY_AMOUNT.matcher(row);
        while (m.find()) {
            double val = parsePositiveAmount(m.group(2));
            if (isReasonableAmount(val)) {
                return new AmountMatch(-1, val, normalizeSign(m.group(1)), m.start(), m.end());
            }
        }

        // Signed number without ₹ (e.g. "-150.00" or "+ 200")
        Matcher s = SIGNED_AMOUNT.matcher(row);
        while (s.find()) {
            String rawNum = s.group(2).replace(",", "");
            // Skip "+91 9876543210" / "+91-..." phone numbers
            String afterMatch = row.substring(s.end()).trim();
            if ("+".equals(normalizeSign(s.group(1))) && "91".equals(rawNum)
                    && afterMatch.matches("^[\\-\\s]?\\d{5,}.*")) {
                continue;
            }
            if (rawNum.startsWith("91") && rawNum.length() >= 10) {
                continue;
            }
            if (rawNum.length() >= 8 && !rawNum.contains(".")) {
                continue;
            }
            double val = parsePositiveAmount(rawNum);
            if (isReasonableAmount(val)) {
                return new AmountMatch(-1, val, normalizeSign(s.group(1)), s.start(), s.end());
            }
        }

        // OCR ₹ -> F quirk at end of row
        Matcher l = LOOSE_RUPEE_PREFIX.matcher(row);
        if (l.find()) {
            double val = parsePositiveAmount(l.group(1));
            if (isReasonableAmount(val)) {
                return new AmountMatch(-1, val, "", l.start(), l.end());
            }
        }
        return null;
    }

    private AmountMatch findBestStandaloneAmount(List<String> rows, long referenceTimeMillis) {
        AmountMatch best = null;
        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i).trim();
            if (shouldIgnoreLine(row) || TIME_PATTERN.matcher(row).matches()
                    || PHONE_ONLY.matcher(row).matches() && row.length() >= 10) {
                continue;
            }
            if (parseDate(row, referenceTimeMillis) != null) {
                continue;
            }
            Matcher m = STANDALONE_NUMBER.matcher(row);
            if (m.matches()) {
                String raw = m.group(2).replace(",", "");
                double val = parsePositiveAmount(raw);
                if (!isReasonableAmount(val)) {
                    continue;
                }
                // Avoid picking lone years like 2025 / 2026
                if (!raw.contains(".") && (val >= 2020 && val <= 2035) && rows.size() > 2) {
                    continue;
                }
                if (best == null || val > best.amount) {
                    best = new AmountMatch(i, val, normalizeSign(m.group(1)), 0, row.length());
                }
            }
        }
        return best;
    }

    private static boolean isReasonableAmount(double val) {
        return val > 0 && val <= 10_000_000 && !Double.isNaN(val) && !Double.isInfinite(val);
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
        if (PHONE_ONLY.matcher(trimmed).matches()
                || (PHONE_DIGITS.matcher(trimmed).matches() && !trimmed.contains("₹"))) {
            return true;
        }
        return false;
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
        if ("+".equals(sign) || RECEIVED_HINT.matcher(context).find()) {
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
