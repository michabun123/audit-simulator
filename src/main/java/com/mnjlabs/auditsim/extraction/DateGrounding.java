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

    private DateGrounding() {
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

    /**
     * True if {@code text} contains {@code date} in a common written form. A date on the 1st of a month may be
     * written as "March 2024"; a date on January 1st may be written as just the year.
     */
    public static boolean appearsIn(LocalDate date, String text) {
        String t = text.toLowerCase(Locale.ROOT);
        int d = date.getDayOfMonth();
        int m = date.getMonthValue();
        int y = date.getYear();
        String month = date.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH).toLowerCase(Locale.ROOT);
        String mon = month.substring(0, 3);
        List<String> forms = new ArrayList<>(List.of(
                String.format("%02d.%02d.%d", d, m, y), String.format("%d.%d.%d", d, m, y),
                String.format("%02d/%02d/%d", d, m, y), String.format("%d/%d/%d", d, m, y),
                String.format("%d-%02d-%02d", y, m, d),
                d + " " + month + " " + y, d + " " + mon + " " + y, month + " " + d + ", " + y, mon + " " + d + ", " + y,
                d + " " + month + ", " + y));
        if (d == 1) {
            forms.add(month + " " + y);
            forms.add(mon + " " + y);
        }
        if (d == 1 && m == 1) {
            forms.add(String.valueOf(y));
        }
        if (d == 31 && m == 12) {
            forms.add("end of " + y);
        }
        return forms.stream().anyMatch(t::contains);
    }
}
