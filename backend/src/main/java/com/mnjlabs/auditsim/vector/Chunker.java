package com.mnjlabs.auditsim.vector;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.extraction.Sentences;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Sentence-window chunking: whole sentences packed up to {@code chunk-max-chars}. Small chunks make retrieval precise
 * and keep the model prompt short — the context budget is spent on the sentence that matters, not its neighbours.
 */
@Component
public class Chunker {

    public record Chunk(String id, String fileId, long documentId, String documentTitle, int ord, String text,
                        String contentHash) {
    }

    private static final java.util.regex.Pattern PARAGRAPH = java.util.regex.Pattern.compile("\\R\\s*\\R");

    private final int maxChars;

    public Chunker(AuditProperties props) {
        this.maxChars = props.vector().chunkMaxChars();
    }

    public List<Chunk> chunk(List<SourceDocument> docs) {
        List<Chunk> out = new ArrayList<>();
        for (SourceDocument d : docs) {
            out.addAll(chunk(d));
        }
        return out;
    }

    /**
     * Windows never cross a paragraph boundary: a letter header ("Date: 14.05.2024") must not be glued to the
     * statement below it — otherwise the statement would look dated and the necessity gate would call the model.
     */
    public List<Chunk> chunk(SourceDocument doc) {
        List<Chunk> out = new ArrayList<>();
        for (String paragraph : PARAGRAPH.split(doc.content())) {
            StringBuilder window = new StringBuilder();
            for (String sentence : Sentences.split(paragraph)) {
                if (!window.isEmpty() && window.length() + 1 + sentence.length() > maxChars) {
                    out.add(chunk(doc, out.size(), window.toString()));
                    window.setLength(0);
                }
                if (!window.isEmpty()) {
                    window.append(' ');
                }
                window.append(sentence);
            }
            if (!window.isEmpty()) {
                out.add(chunk(doc, out.size(), window.toString()));
            }
        }
        return out;
    }

    private static Chunk chunk(SourceDocument doc, int ord, String text) {
        String id = doc.id() + ":" + doc.contentHash().substring(0, 12) + ":" + ord;
        return new Chunk(id, doc.fileId(), doc.id(), doc.title(), ord, text, doc.contentHash());
    }
}
