package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.extraction.PassageRetriever.Passage;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * The model proposes; this class decides what is admissible. Deterministic, zero extra model calls.
 * <ul>
 *   <li>the quote must appear verbatim (whitespace/case-insensitive) in a passage that was actually sent;</li>
 *   <li>the company must appear in that passage;</li>
 *   <li>every date must be WRITTEN in the quote — a date the model inferred (e.g. from a letter header) is dropped;
 *       a date written only as a month or year becomes its CONSERVATIVE bound ("since 2019" → from 2019-12-31).</li>
 * </ul>
 * Rejected or downgraded evidence is never silently "fixed": the reasons travel with the result.
 */
@Component
public class EvidenceValidator {

    /** Part of the model extractor's cache key: changing validation rules re-validates cached extractions. */
    public static final String VERSION = "3";

    public record Validated(boolean accepted, String company, LocalDate validFrom, LocalDate validTo, String quote,
                            Passage passage, List<String> notes) {
    }

    public Validated validate(ModelAnswer a, List<Passage> passages) {
        List<String> notes = new ArrayList<>();
        String quote = blankToNull(a.quote());
        if (quote == null) {
            return reject("no quote returned", notes);
        }
        Passage source = findPassage(quote, passages);
        if (source == null) {
            return reject("quote not found verbatim in the retrieved passages: \""
                    + (quote.length() > 160 ? quote.substring(0, 160) + "…" : quote) + "\"", notes);
        }
        String company = blankToNull(a.company());
        if (company == null || !Sentences.normalize(source.text()).contains(Sentences.normalize(company))) {
            return reject("company '" + company + "' does not appear in the source passage", notes);
        }
        LocalDate from = groundedDate("validFrom", a.validFrom(), quote, notes);
        LocalDate to = groundedDate("validTo", a.validTo(), quote, notes);
        if (from != null && to != null && to.isBefore(from)) {
            // e.g. "Since 2019 …": the model also returned 2019 as an END date; at year precision the bounds invert.
            notes.add("validTo " + to + " dropped: before validFrom " + from + " (not supported by the text)");
            to = null;
        }
        return new Validated(true, company, from, to, quote, source, notes);
    }

    private static LocalDate groundedDate(String field, String raw, String quote, List<String> notes) {
        String v = blankToNull(raw);
        if (v == null) {
            return null;
        }
        if (v.matches("\\d{4}")) {
            // Year-only precision → the CONSERVATIVE bound: "since 2019" proves validity only from the end of 2019,
            // "until 2019" only up to its start. Never claims more than the text says.
            int year = Integer.parseInt(v);
            if (!quote.contains(v)) {
                notes.add(field + " " + v + " dropped: not written in the quoted evidence");
                return null;
            }
            LocalDate bound = "validFrom".equals(field) ? LocalDate.of(year, 12, 31) : LocalDate.of(year, 1, 1);
            notes.add(field + " year-only '" + v + "' → conservative bound " + bound);
            return bound;
        }
        try {
            LocalDate d = LocalDate.parse(v);
            boolean from = "validFrom".equals(field);
            switch (DateGrounding.precision(d, quote)) {
                case EXACT -> {
                    return d;
                }
                case MONTH -> {
                    LocalDate bound = from ? d.withDayOfMonth(d.lengthOfMonth()) : d.withDayOfMonth(1);
                    notes.add(field + " only month written → conservative bound " + bound);
                    return bound;
                }
                case YEAR -> {
                    LocalDate bound = from ? LocalDate.of(d.getYear(), 12, 31) : LocalDate.of(d.getYear(), 1, 1);
                    notes.add(field + " only year written → conservative bound " + bound);
                    return bound;
                }
                case NONE -> notes.add(field + " " + d + " dropped: not written in the quoted evidence");
            }
        } catch (DateTimeParseException e) {
            notes.add(field + " '" + v + "' dropped: not a date");
        }
        return null;
    }

    private static Passage findPassage(String quote, List<Passage> passages) {
        String q = Sentences.normalize(quote);
        return passages.stream().filter(p -> Sentences.normalize(p.text()).contains(q)).findFirst().orElse(null);
    }

    private static Validated reject(String why, List<String> notes) {
        notes.add(why);
        return new Validated(false, null, null, null, null, null, notes);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() || "null".equalsIgnoreCase(s.strip()) ? null : s.strip();
    }
}
