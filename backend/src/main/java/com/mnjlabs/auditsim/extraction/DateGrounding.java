package com.mnjlabs.auditsim.extraction;

import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dates in text: parsing the numeric forms the text rules understand, and checking that a date a model returned
 * is actually WRITTEN in the quoted evidence (the main defence against a model "inventing" a date).
 */
public final class DateGrounding {

    /** dd.mm.yyyy, dd/mm/yyyy, yyyy-mm-dd. */
    static final Pattern NUMERIC_DATE = Pattern.compile("\\b(\\d{1,2})[./](\\d{1,2})[./](\\d{4})\\b|\\b(\\d{4})-(\\d{2})-(\\d{2})\\b");

    /** Any written date-like expression: numeric dates, month names, or a 4-digit year. */
    private static final Pattern ANY_DATE = Pattern.compile(
            "\\b\\d{1,2}[./]\\d{1,2}[./]\\d{4}\\b|\\b\\d{4}-\\d{2}-\\d{2}\\b|\\b(19|20)\\d{2}\\b"
                    + "|(?i)\\b(jan(uary)?|feb(ruary)?|mar(ch)?|apr(il)?|may|june?|july?|aug(ust)?|sep(tember)?|oct(ober)?"
                    + "|nov(ember)?|dec(ember)?)\\b");

    private DateGrounding() {
    }

    /**
     * Used by the model necessity gate: if no relevant passage contains ANY date expression, a model cannot
     * produce a grounded date — so it is not called.
     */
    public static boolean hasDateExpression(String text) {
        return ANY_DATE.matcher(text).find();
    }

    static List<Found> numericDates(String text) {
        List<Found> out = new ArrayList<>();
        Matcher m = NUMERIC_DATE.matcher(text);
        while (m.find()) {
            try {
                LocalDate d = m.group(1) != null
                        ? LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)))
                        : LocalDate.of(Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)));
                out.add(new Found(d, m.start(), m.end()));
            } catch (java.time.DateTimeException ignored) {
                // not a real calendar date
            }
        }
        return out;
    }

    record Found(LocalDate date, int start, int end) {
    }

    /** How precisely a date is actually WRITTEN in the evidence. */
    public enum Precision { EXACT, MONTH, YEAR, NONE }

    /**
     * Precision with which {@code date} is written in {@code text}: the exact day ("3 March 2024", "01.02.2023",
     * "end of 2025" for Dec 31), only its month ("March 2024"), only its year ("2019"), or not at all.
     * Callers must not claim more precision than the text has.
     */
    public static Precision precision(LocalDate date, String text) {
        String t = text.toLowerCase(Locale.ROOT);
        int d = date.getDayOfMonth();
        int m = date.getMonthValue();
        int y = date.getYear();
        String month = date.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH).toLowerCase(Locale.ROOT);
        String mon = month.substring(0, 3);
        List<String> exact = new ArrayList<>(List.of(
                String.format("%02d.%02d.%d", d, m, y), String.format("%d.%d.%d", d, m, y),
                String.format("%02d/%02d/%d", d, m, y), String.format("%d/%d/%d", d, m, y),
                String.format("%d-%02d-%02d", y, m, d),
                d + " " + month + " " + y, d + " " + mon + " " + y, month + " " + d + ", " + y, mon + " " + d + ", " + y,
                d + " " + month + ", " + y));
        if (d == 31 && m == 12) {
            exact.add("end of " + y);
        }
        if (exact.stream().anyMatch(t::contains)) {
            return Precision.EXACT;
        }
        if (t.contains(month + " " + y) || t.contains(mon + " " + y)) {
            return Precision.MONTH;
        }
        return t.matches("(?s).*\\b" + y + "\\b.*") ? Precision.YEAR : Precision.NONE;
    }

    /** True if the exact day is written in the text. */
    public static boolean appearsIn(LocalDate date, String text) {
        return precision(date, text) == Precision.EXACT;
    }
}
