package com.pranith.spendwise;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fuses OCR lines from ML Kit's Latin recognizer (sharpest English letters & digits)
 * with ML Kit's Devanagari recognizer (native Indian Rupee "₹" recognition).
 *
 * Pure Java so it can be unit-tested without Android.
 *
 * Why this exists:
 * - Latin OCR reads "Flipkart" and "342" accurately, but lacks "₹" and often turns "₹200" into "7200" or "5200".
 * - Devanagari OCR reads "₹" natively, but can weaken stylized English words or confuse tight digits (e.g. "342" -> "349").
 * Merging both keeps Latin's crisp text/digits while trusting Devanagari to locate and confirm "₹" (and sign).
 */
public final class DualOcrMerger {

    private DualOcrMerger() {
    }

    // Rupee amount extracted from Devanagari OCR (after normalizing र/रु./₨ -> ₹)
    private static final Pattern DEV_RUPEE_AMOUNT = Pattern.compile(
            "([+\\-\u2212])?[\\s\\u00A0]*₹[\\s\\u00A0]*"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)(?!\\d)");

    // Candidate numeric token in Latin OCR (optionally preceded by a misread ₹ prefix like 7/5/2/3/R/F/t/€/£/¥/?)
    private static final Pattern LATIN_NUMBER_TOKEN = Pattern.compile(
            "(?:(?<![A-Za-z0-9/])([+\\-\u2212])[\\s\\u00A0]*)?"
                    + "(?:([₹₨€£¥§ƒFfRt?])[\\s\\u00A0]*)?"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)(?!\\d)");

    // Detached single digit (like "7 200" or "5 342") in Latin OCR
    private static final Pattern LATIN_DETACHED_PREFIX = Pattern.compile(
            "(?:(?<![A-Za-z0-9/])([+\\-\u2212])[\\s\\u00A0]*)?"
                    + "([2357])[\\s\\u00A0]+"
                    + "(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d{1,2})?|\\d+(?:\\.\\d{1,2})?)(?!\\d)");

    private static final String GLUED_RUPEE_CONFUSIONS = "75231tTfFrR?";

    /** Normalizes Devanagari/legacy rupee glyphs (र, रु., ₨) before digits into standard ₹. */
    public static String normalizeRupee(String text) {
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
            } else if (c == '\u20A8') {
                if (sb == null) {
                    sb = new StringBuilder(text);
                }
                sb.setCharAt(i, '₹');
            }
        }
        String normalized = sb != null ? sb.toString() : text;
        if (normalized.indexOf('\u0930') >= 0) {
            normalized = normalized
                    .replaceAll("रु\\.?[\\s\\u00A0]*(?=\\d)", "₹")
                    .replaceAll("र[\\s\\u00A0]*(?=\\d)", "₹");
        }
        return normalized;
    }

    /**
     * Merges positioned OCR lines from Latin (primary) and Devanagari (rupee-verifier).
     */
    public static List<UpiScreenshotParser.OcrLine> merge(
            List<UpiScreenshotParser.OcrLine> rawLatin,
            List<UpiScreenshotParser.OcrLine> rawDev) {
        List<UpiScreenshotParser.OcrLine> latin = normalizeList(rawLatin);
        List<UpiScreenshotParser.OcrLine> dev = normalizeList(rawDev);

        if (latin.isEmpty()) {
            return dev;
        }
        if (dev.isEmpty()) {
            return latin;
        }

        boolean[] devUsed = new boolean[dev.size()];
        List<UpiScreenshotParser.OcrLine> result = new ArrayList<>(latin.size() + 2);

        for (int i = 0; i < latin.size(); i++) {
            UpiScreenshotParser.OcrLine l = latin.get(i);

            // Find all Devanagari lines overlapping this Latin line vertically & horizontally.
            List<Integer> overlaps = findOverlaps(l, dev);
            String updatedText = l.text;
            int updatedLeft = l.left;

            for (int devIdx : overlaps) {
                UpiScreenshotParser.OcrLine d = dev.get(devIdx);
                devUsed[devIdx] = true;

                Matcher dm = DEV_RUPEE_AMOUNT.matcher(d.text);
                while (dm.find()) {
                    String devSign = normalizeSign(dm.group(1));
                    String devNum = dm.group(2);
                    String fixed = applyRupeeConfirmation(updatedText, devSign, devNum);
                    if (fixed != null && !fixed.equals(updatedText)) {
                        updatedText = fixed;
                        updatedLeft = Math.min(updatedLeft, d.left);
                    }
                }
            }

            // Handle case where Latin split "₹" (misread as lone "7"/"5"/"R"/etc.) into its own box
            // right next to the numeric Latin box while Devanagari read the combined "₹200".
            if (updatedText.equals(l.text) && isLoneMisreadPrefix(l.text) && !overlaps.isEmpty()) {
                boolean devHasRupee = false;
                for (int devIdx : overlaps) {
                    if (DEV_RUPEE_AMOUNT.matcher(dev.get(devIdx).text).find()) {
                        devHasRupee = true;
                        break;
                    }
                }
                if (devHasRupee && hasAdjacentNumericLine(l, latin, i)) {
                    updatedText = "₹";
                }
            }

            result.add(new UpiScreenshotParser.OcrLine(
                    updatedText, updatedLeft, l.top, l.right, l.bottom));
        }

        // Keep any Devanagari ₹ amount line that Latin missed entirely.
        for (int j = 0; j < dev.size(); j++) {
            if (!devUsed[j]) {
                UpiScreenshotParser.OcrLine d = dev.get(j);
                if (DEV_RUPEE_AMOUNT.matcher(d.text).find()) {
                    result.add(d);
                }
            }
        }

        return result;
    }

    private static List<UpiScreenshotParser.OcrLine> normalizeList(
            List<UpiScreenshotParser.OcrLine> input) {
        List<UpiScreenshotParser.OcrLine> out = new ArrayList<>();
        if (input == null) {
            return out;
        }
        for (UpiScreenshotParser.OcrLine line : input) {
            if (line == null) {
                continue;
            }
            String text = normalizeRupee(line.text);
            if (!text.isEmpty()) {
                out.add(new UpiScreenshotParser.OcrLine(
                        text, line.left, line.top, line.right, line.bottom));
            }
        }
        return out;
    }

    private static List<Integer> findOverlaps(UpiScreenshotParser.OcrLine target,
                                              List<UpiScreenshotParser.OcrLine> pool) {
        List<Integer> indices = new ArrayList<>();
        for (int j = 0; j < pool.size(); j++) {
            UpiScreenshotParser.OcrLine d = pool.get(j);
            int minH = Math.min(target.height(), d.height());
            float dy = Math.abs(target.centerY() - d.centerY());
            if (dy > Math.max(14f, minH * 0.65f)) {
                continue;
            }
            // Allow small left overhang so a leading "₹" box still matches the number box
            boolean xOverlap = d.left <= target.right + 20 && d.right >= target.left - 40;
            if (xOverlap) {
                indices.add(j);
            }
        }
        return indices;
    }

    private static boolean isLoneMisreadPrefix(String text) {
        String t = text.trim();
        return t.length() == 1 && "7523RFft€£¥§?".indexOf(t.charAt(0)) >= 0;
    }

    private static boolean hasAdjacentNumericLine(UpiScreenshotParser.OcrLine prefix,
                                                  List<UpiScreenshotParser.OcrLine> latin,
                                                  int prefixIndex) {
        for (int k = 0; k < latin.size(); k++) {
            if (k == prefixIndex) {
                continue;
            }
            UpiScreenshotParser.OcrLine other = latin.get(k);
            float dy = Math.abs(other.centerY() - prefix.centerY());
            if (dy > Math.max(14f, Math.min(other.height(), prefix.height()) * 0.65f)) {
                continue;
            }
            int gap = other.left - prefix.right;
            if (gap >= -12 && gap <= Math.max(36, prefix.height())
                    && other.text.matches("^[\\s\\u00A0]*\\d[\\d,\\.]*$")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Given a Latin line and a Devanagari-confirmed rupee amount (sign + digits),
     * fixes Latin's missing or misread ₹ prefix while preserving Latin's crisp digits and text.
     * Returns null if no safe match is found.
     */
    private static String applyRupeeConfirmation(String latinText, String devSign, String devNum) {
        String devRaw = stripCommas(devNum);

        // 1. Check detached digit prefix like "7 200" or "5 342"
        Matcher det = LATIN_DETACHED_PREFIX.matcher(latinText);
        while (det.find()) {
            String latinSign = normalizeSign(det.group(1));
            String latinNum = det.group(3);
            if (digitsSimilar(stripCommas(latinNum), devRaw)) {
                String sign = !latinSign.isEmpty() ? latinSign : devSign;
                return latinText.substring(0, det.start())
                        + sign + "₹" + latinNum
                        + latinText.substring(det.end());
            }
        }

        // 2. Check normal or glued-prefix numeric token in Latin
        Matcher m = LATIN_NUMBER_TOKEN.matcher(latinText);
        while (m.find()) {
            String latinSign = normalizeSign(m.group(1));
            String symbolPrefix = m.group(2);
            String latinNum = m.group(3);
            String latinRaw = stripCommas(latinNum);

            // If Latin already read ₹/₨ cleanly, keep Latin's text untouched!
            if ("₹".equals(symbolPrefix) || "₨".equals(symbolPrefix)) {
                return latinText;
            }

            // Case A: Latin glued "₹" onto the front as "7", "5", "2", "3", "1" (e.g. "7200" vs "₹200",
            //         "7342" vs "₹349", "71,250.50" vs "₹1,250.50").
            if (latinRaw.length() == devRaw.length() + 1
                    && GLUED_RUPEE_CONFUSIONS.indexOf(latinRaw.charAt(0)) >= 0
                    && (symbolPrefix == null || symbolPrefix.isEmpty())) {
                String trimmedNum = stripLeadingOneCharAndComma(latinNum);
                if (digitsSimilar(stripCommas(trimmedNum), devRaw)) {
                    String sign = !latinSign.isEmpty() ? latinSign : devSign;
                    return latinText.substring(0, m.start())
                            + sign + "₹" + trimmedNum
                            + latinText.substring(m.end());
                }
            }

            // Case B: Same digit length (Latin dropped ₹ or misread it as R/F/t/€/£/?)
            if (digitsSimilar(latinRaw, devRaw)) {
                String sign = !latinSign.isEmpty() ? latinSign : devSign;
                return latinText.substring(0, m.start())
                        + sign + "₹" + latinNum
                        + latinText.substring(m.end());
            }
        }
        return null;
    }

    private static String stripLeadingOneCharAndComma(String formattedNum) {
        String s = formattedNum.substring(1);
        if (s.startsWith(",")) {
            s = s.substring(1);
        }
        return s;
    }

    private static String stripCommas(String text) {
        return text.replace(",", "");
    }

    private static String normalizeSign(String sign) {
        if (sign == null) {
            return "";
        }
        return "\u2212".equals(sign) ? "-" : sign;
    }

    /**
     * Checks whether two numeric strings represent the same amount allowing small OCR digit drift
     * (e.g. Devanagari reading "342" as "349"). Requires matching integer/decimal structure.
     */
    static boolean digitsSimilar(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        if (a.length() != b.length()) {
            return false;
        }
        int dotA = a.indexOf('.');
        int dotB = b.indexOf('.');
        if (dotA != dotB) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            if (a.charAt(i) != b.charAt(i)) {
                diff++;
            }
        }
        if (a.length() <= 1) {
            return diff == 0;
        }
        if (a.length() <= 4) {
            return diff <= 1;
        }
        return diff <= Math.max(1, a.length() / 3);
    }
}
