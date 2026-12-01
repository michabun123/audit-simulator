package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.SourceDocument;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tier 1 escalation: deterministic, explainable, ~free. Finds "interested party" statements in documents,
 * the company they name, and validity dates written in numeric form with a keyword (since / until / as of …).
 * A statement without a usable date becomes an UNDATED fact — honest evidence that keeps the condition UNKNOWN.
 */
@Component
public class TextRuleExtractor {

    public static final String VERSION = "text-rule-2";

    private static final Pattern MENTION = Pattern.compile(
            "(?i)\\b(interested party|controlling shareholder|shareholder|director of)\\b|\\bholds\\s+\\d+(?:\\.\\d+)?\\s*%|בעל עניין");
    private static final Pattern NEGATION = Pattern.compile("(?i)\\b(is not|was not|isn't|wasn't|never)\\b");
    private static final Pattern COMPANY = Pattern.compile(
            "\\b([A-Z][\\w&\\-]*(?:\\s+[A-Z][\\w&\\-]*){0,4}\\s+(?:Ltd|Inc|LLC|Corp)\\.?)");
    private static final Pattern DATE_KEYWORD = Pattern.compile(
            "\\b(as of|as at|since|from|effective|starting|until|till|through|to|ended on)\\b");
    private static final int LOOKBACK = 25;

    public List<Fact> extract(String fileId, List<SourceDocument> docs, String basisHash) {
        Map<String, Fact> unique = new LinkedHashMap<>();
        for (SourceDocument doc : docs) {
            for (String sentence : Sentences.split(doc.content())) {
                Fact f = fromSentence(fileId, doc, sentence, basisHash);
                if (f != null) {
                    unique.putIfAbsent(f.valueText() + "|" + f.validFrom() + "|" + f.validTo(), f);
                }
            }
        }
        return List.copyOf(unique.values());
    }

    Fact fromSentence(String fileId, SourceDocument doc, String sentence, String basisHash) {
        if (!MENTION.matcher(sentence).find() || NEGATION.matcher(sentence).find()) {
            return null;
        }
        Matcher cm = COMPANY.matcher(sentence);
        if (!cm.find()) {
            return null;
        }
        String company = cm.group(1).strip();
        String lower = sentence.toLowerCase(Locale.ROOT);
        boolean ended = lower.contains("no longer");
        LocalDate from = null;
        LocalDate to = null;
        for (DateGrounding.Found d : DateGrounding.numericDates(sentence)) {
            // The keyword NEAREST to the date decides its role ("from 01.01.2020 to 31.12.2022").
            String keyword = nearestKeyword(lower.substring(Math.max(0, d.start() - LOOKBACK), d.start()));
            if (keyword == null) {
                continue;
            }
            switch (keyword) {
                case "as of", "as at" -> {
                    from = d.date();
                    to = d.date();
                }
                case "since" -> {
                    if (ended) {
                        to = d.date().minusDays(1);
                    } else {
                        from = d.date();
                    }
                }
                case "from", "effective", "starting" -> from = d.date();
                default -> to = d.date();   // until, till, through, to, ended on
            }
        }
        boolean dated = from != null || to != null;
        return new Fact(null, fileId, FactType.INTERESTED_PARTY, null, null, company, from, to, false, Method.TEXT_RULE,
                false, dated ? 0.7 : 0.5, "document:" + doc.id(), doc.id(), clip(sentence), VERSION, basisHash);
    }

    private static String nearestKeyword(String before) {
        Matcher m = DATE_KEYWORD.matcher(before);
        String last = null;
        while (m.find()) {
            last = m.group(1);
        }
        return last;
    }

    private static String clip(String s) {
        return s.length() > 400 ? s.substring(0, 400) + "…" : s;
    }
}
