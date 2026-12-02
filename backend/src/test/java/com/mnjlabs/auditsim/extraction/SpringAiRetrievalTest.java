package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.engine.RunContext;
import com.mnjlabs.auditsim.vector.Chunker;
import com.mnjlabs.auditsim.vector.VectorIndex;
import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Spring AI structured output, chunking, and the model NECESSITY GATE ("AI only when absolutely necessary"). */
class SpringAiRetrievalTest {

    static AuditProperties props(int maxContextChars) {
        return new AuditProperties(new AuditProperties.Model(true, "m", 3, maxContextChars, 200),
                new AuditProperties.Vector(true, 768, "search_query: ", "search_document: ", 320, 50, 0.85, Duration.ofSeconds(1)),
                new AuditProperties.Run(500, 10), new AuditProperties.Demo(false, false, 20), List.of());
    }

    /** Records every prompt; answers with a canned JSON. */
    static final class RecordingModel implements LocalModelClient {
        final List<String> prompts = new ArrayList<>();
        String answer = "{\"quote\":\"\",\"company\":\"\",\"validFrom\":\"\",\"validTo\":\"\"}";

        @Override
        public Reply complete(String system, String user, Map<String, Object> jsonSchema) {
            prompts.add(user);
            return new Reply(answer, 150, 30);
        }

        @Override
        public String modelName() {
            return "rec";
        }
    }

    private static SourceDocument doc(long id, String content) {
        return new SourceDocument(id, "X", "doc" + id, "LETTER", content, Hashing.sha256(content), null);
    }

    private static Fact textFact(String company) {
        return new Fact(9L, "X", FactType.INTERESTED_PARTY, null, null, company, null, null, false, Method.TEXT_RULE,
                false, 0.5, "document:1", 1L, "q", TextRuleExtractor.VERSION, "b");
    }

    private ModelExtractor extractor(RecordingModel model, int maxContextChars) {
        AuditProperties p = props(maxContextChars);
        VectorIndex vectors = mock(VectorIndex.class);
        when(vectors.available()).thenReturn(false);
        return new ModelExtractor(new PassageRetriever(new Chunker(p), vectors, p), model, new EvidenceValidator(), p);
    }

    @Test
    void fileB_statementKnownButNoDateAnywhere_modelIsNotCalled() {
        RecordingModel model = new RecordingModel();
        List<SourceDocument> docs = List.of(doc(1, "Date: 14.05.2024\n\nIn previous years the file owner was an "
                + "interested party in Galil Trading Ltd. The current involvement is not described."));

        Extraction ex = extractor(model, 900).extract("B", docs, "b", List.of(textFact("Galil Trading Ltd.")),
                new RunContext(10, false));

        assertThat(ex.outcome()).isEqualTo("NOT_NECESSARY");
        assertThat(ex.detail()).contains("contains a date");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void fileD_dateOnlyInProse_modelCalledWithOnlyTheRelevantChunk() {
        RecordingModel model = new RecordingModel();
        String s = "Following the share transfer agreement signed on 3 March 2024, the file owner holds 30% of "
                + "Negev Steel Ltd. and this holding remained unchanged through the end of 2025.";
        model.answer = "{\"quote\":\"" + s + "\",\"company\":\"Negev Steel Ltd.\",\"validFrom\":\"2024-03-03\","
                + "\"validTo\":\"2025-12-31\"}";
        List<SourceDocument> docs = List.of(doc(1, "Share transfer note.\n\n" + s), doc(2, "Unrelated: the lease runs 36 months."));

        Extraction ex = extractor(model, 900).extract("D", docs, "b", List.of(textFact("Negev Steel Ltd.")),
                new RunContext(10, false));

        assertThat(ex.outcome()).isEqualTo("FOUND");
        assertThat(ex.modelCalled()).isTrue();
        assertThat(ex.facts().getFirst().validFrom()).hasToString("2024-03-03");
        assertThat(model.prompts).singleElement().satisfies(p -> {
            assertThat(p).contains("Negev Steel").doesNotContain("lease").doesNotContain("Share transfer note.");
            assertThat(p).doesNotContain("(doc1)");          // no titles/labels in the context
        });
    }

    @Test
    void nothingRelevantLexicallyOrSemantically_modelIsNotCalled() {
        RecordingModel model = new RecordingModel();
        Extraction ex = extractor(model, 900).extract("X", List.of(doc(1, "Monthly balances were positive.")), "b",
                List.of(), new RunContext(10, false));

        assertThat(ex.outcome()).isEqualTo("NOT_NECESSARY");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void budgetSpent_isDeferredNotCachedAsAnswer() {
        RecordingModel model = new RecordingModel();
        List<SourceDocument> docs = List.of(doc(1, "Since 01.02.2023 the file owner holds 25% of Sharon Foods Ltd. as of March 2023."));

        Extraction ex = extractor(model, 900).extract("X", docs, "b", List.of(textFact("Sharon Foods Ltd.")),
                new RunContext(0, false));

        assertThat(ex.outcome()).isEqualTo("DEFERRED");
        assertThat(ex.cacheable()).isFalse();
        assertThat(model.prompts).isEmpty();
    }

    @Test
    void contextBudgetIsAHardCap() {
        RecordingModel model = new RecordingModel();
        String longDated = "In 2021 the file owner was a director of Big Co Ltd. " + "x".repeat(300);
        List<SourceDocument> docs = List.of(doc(1, longDated), doc(2, longDated + " again"), doc(3, longDated + " more"));

        extractor(model, 150).extract("X", docs, "b", List.of(textFact("Big Co Ltd.")), new RunContext(10, false));

        String passages = model.prompts.getFirst().split("\n\nQuestion")[0];
        assertThat(passages.length()).isLessThan(150 + 40);
    }

    @Test
    @SuppressWarnings("unchecked")
    void structuredOutputSchemaIsEvidenceFirst() {
        Map<String, Object> schema = ModelExtractor.evidenceFirstSchema(new BeanOutputConverter<>(ModelAnswer.class));

        assertThat(((Map<String, Object>) schema.get("properties")).keySet())
                .containsExactly("quote", "company", "validFrom", "validTo");
    }

    @Test
    void beanOutputConverterParsesModelJson() {
        ModelAnswer a = new BeanOutputConverter<>(ModelAnswer.class).convert("""
                {"quote":"q","company":"X Ltd.","validFrom":"","validTo":""}""");
        assertThat(a.found()).isTrue();
        assertThat(a.company()).isEqualTo("X Ltd.");
    }

    @Test
    void chunkerPacksWholeSentencesIntoSmallWindows() {
        String text = "First sentence is here. Second sentence follows. " + "Third one is longer than the others by far. ".repeat(10);
        List<Chunker.Chunk> chunks = new Chunker(props(900)).chunk(doc(7, text));

        assertThat(chunks).hasSizeGreaterThan(1);
        chunks.forEach(c -> assertThat(c.text().length()).isLessThanOrEqualTo(320));
        assertThat(chunks.getFirst().id()).startsWith("7:");
    }

    @Test
    void dateExpressionDetector() {
        assertThat(DateGrounding.hasDateExpression("signed on 3 March 2024")).isTrue();
        assertThat(DateGrounding.hasDateExpression("Since 2019 the owner")).isTrue();
        assertThat(DateGrounding.hasDateExpression("In previous years the owner was an interested party")).isFalse();
    }
}
