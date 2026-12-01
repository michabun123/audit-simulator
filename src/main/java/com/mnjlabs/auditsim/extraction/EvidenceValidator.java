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
 *   <li>every date must be WRITTEN in the quote — a date the model inferred (e.g. from a letter header) is dropped.</li>
 * </ul>
 * Rejected or downgraded evidence is never silently "fixed": the reasons travel with the result.
 */
@Component
public class EvidenceValidator {

    public record Validated(boolean accepted, String company, LocalDate validFrom, LocalDate validTo, String quote,
                            Passage passage, List<String> notes) {
    }

    public Validated validate(ModelAnswer a, List<Passage> passages) {
        List<String> notes = new ArrayList<>();
        String quote = blankToNull(a.quote());
        if (quote == null) {
            return reject("no quote returned", notes);
        }
        Passage source = findPassage(quote, a.passage(), passages);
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
        return new Validated(true, company, from, to, quote, source, notes);
    }

    private static LocalDate groundedDate(String field, String raw, String quote, List<String> notes) {
        String v = blankToNull(raw);
        if (v == null) {
            return null;
        }
        try {
            LocalDate d = LocalDate.parse(v);
            if (DateGrounding.appearsIn(d, quote)) {
                return d;
            }
            notes.add(field + " " + d + " dropped: not written in the quoted evidence");
        } catch (DateTimeParseException e) {
            notes.add(field + " '" + v + "' dropped: not a date");
        }
        return null;
    }

    private static Passage findPassage(String quote, int hint, List<Passage> passages) {
        String q = Sentences.normalize(quote);
        if (hint >= 1 && hint <= passages.size() && Sentences.normalize(passages.get(hint - 1).text()).contains(q)) {
            return passages.get(hint - 1);
        }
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
