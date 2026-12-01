package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.SourceDocument;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Retrieval for the model step, scoped to ONE file's documents (the "R" of RAG). Lexical scoring is enough here:
 * the search space is a handful of documents, it runs offline, and every passage it picks is explainable.
 * (At scale or for paraphrase-heavy text: hybrid BM25 + multilingual embeddings over the escalated files only.)
 */
@Component
public class PassageRetriever {

    private static final Pattern PARAGRAPH = Pattern.compile("\\R\\s*\\R");

    public record Passage(int n, long documentId, String documentTitle, String text) {
    }

    public List<Passage> top(List<SourceDocument> docs, List<String> terms, int max, int maxChars) {
        record Scored(SourceDocument doc, String text, int score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (SourceDocument doc : docs) {
            for (String para : PARAGRAPH.split(doc.content())) {
                String p = para.strip();
                String lower = p.toLowerCase(Locale.ROOT);
                int score = 0;
                for (String term : terms) {
                    int idx = lower.indexOf(term);
                    while (idx >= 0) {
                        score++;
                        idx = lower.indexOf(term, idx + term.length());
                    }
                }
                if (score > 0) {
                    scored.add(new Scored(doc, p, score));
                }
            }
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed());
        List<Passage> out = new ArrayList<>();
        for (Scored s : scored) {
            if (out.size() == max) {
                break;
            }
            String text = s.text().length() > maxChars ? s.text().substring(0, maxChars) : s.text();
            out.add(new Passage(out.size() + 1, s.doc().id(), s.doc().title(), text));
        }
        return out;
    }
}
