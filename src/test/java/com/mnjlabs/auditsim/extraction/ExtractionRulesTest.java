package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.SourceDocument;
import com.mnjlabs.auditsim.extraction.EvidenceValidator.Validated;
import com.mnjlabs.auditsim.extraction.PassageRetriever.Passage;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExtractionRulesTest {

    private final TextRuleExtractor rules = new TextRuleExtractor();
    private final EvidenceValidator validator = new EvidenceValidator();

    private static SourceDocument doc(String content) {
        return new SourceDocument(7, "X", "t", "LETTER", content, Hashing.sha256(content), null);
    }

    private List<Fact> extract(String text) {
        return rules.extract("X", List.of(doc(text)), "basis");
    }

    @Test
    void sinceDateBecomesOpenEndedInterval() {
        Fact f = extract("It was recorded that the file owner holds 25% of Sharon Foods Ltd. since 01.02.2023.").getFirst();
        assertThat(f.valueText()).isEqualTo("Sharon Foods Ltd.");
        assertThat(f.validFrom()).isEqualTo(LocalDate.of(2023, 2, 1));
        assertThat(f.validTo()).isNull();
        assertThat(f.quote()).contains("Sharon Foods");
    }

    @Test
    void fromToAndAsOfAreParsed() {
        Fact range = extract("The owner was a director of Tavor Print Ltd. from 01.01.2020 to 31.12.2022.").getFirst();
        assertThat(range.validFrom()).isEqualTo(LocalDate.of(2020, 1, 1));
        assertThat(range.validTo()).isEqualTo(LocalDate.of(2022, 12, 31));
        Fact point = extract("As of 31.12.2025 the owner is an interested party in Gilboa Transport Ltd.").getFirst();
        assertThat(point.validFrom()).isEqualTo(LocalDate.of(2025, 12, 31)).isEqualTo(point.validTo());
    }

    @Test
    void fileB_statementWithoutDateIsAnUndatedFact() {
        List<Fact> facts = extract("Date: 14.05.2024\n\nIn previous years the file owner was an interested party in Galil Trading Ltd.");
        assertThat(facts).singleElement().satisfies(f -> {
            assertThat(f.dated()).isFalse();
            assertThat(f.valueText()).isEqualTo("Galil Trading Ltd.");
        });
    }

    @Test
    void negationsAndMentionsWithoutCompanyAreIgnored() {
        assertThat(extract("The owner is not an interested party in Hadar Tech Ltd.")).isEmpty();
        assertThat(extract("The owner is a shareholder in several companies.")).isEmpty();
        assertThat(extract("The owner mentioned business contacts with Hadar Tech Ltd.")).isEmpty();
    }

    @Test
    void noLongerSinceClosesTheInterval() {
        Fact f = extract("The owner is no longer a shareholder of Ofek Packaging Ltd. since 01.07.2024.").getFirst();
        assertThat(f.validTo()).isEqualTo(LocalDate.of(2024, 6, 30));
    }

    // ---------- model output validation ----------

    private static final List<Passage> B_PASSAGES = List.of(
            new Passage(1, 11, "Accountant letter", "In previous years the file owner was an interested party in Galil Trading Ltd."),
            new Passage(2, 11, "Accountant letter", "Date: 14.05.2024"));

    @Test
    void fileB_dateTakenFromLetterHeaderIsDroppedNotTrusted() {
        Validated v = validator.validate(new ModelAnswer(true, "Galil Trading Ltd.", "2024-05-14", "",
                "In previous years the file owner was an interested party in Galil Trading Ltd.", 1), B_PASSAGES);

        assertThat(v.accepted()).isTrue();
        assertThat(v.validFrom()).isNull();
        assertThat(v.notes()).anyMatch(n -> n.contains("not written in the quoted evidence"));
    }

    @Test
    void quoteThatIsNotVerbatimIsRejected() {
        Validated v = validator.validate(new ModelAnswer(true, "Galil Trading Ltd.", "", "",
                "The owner is currently an interested party in Galil Trading Ltd.", 1), B_PASSAGES);
        assertThat(v.accepted()).isFalse();
    }

    @Test
    void companyNotInSourceIsRejected() {
        Validated v = validator.validate(new ModelAnswer(true, "Negev Steel Ltd.", "", "",
                "In previous years the file owner was an interested party in Galil Trading Ltd.", 1), B_PASSAGES);
        assertThat(v.accepted()).isFalse();
    }

    @Test
    void fileD_datesWrittenInProseAreGrounded() {
        String s = "Following the share transfer agreement signed on 3 March 2024, the file owner holds 30% of Negev Steel Ltd. "
                + "and this holding remained unchanged through the end of 2025.";
        Validated v = validator.validate(new ModelAnswer(true, "Negev Steel Ltd.", "2024-03-03", "2025-12-31", s, 1),
                List.of(new Passage(1, 5, "Share transfer note", s)));
        assertThat(v.accepted()).isTrue();
        assertThat(v.validFrom()).isEqualTo(LocalDate.of(2024, 3, 3));
        assertThat(v.validTo()).isEqualTo(LocalDate.of(2025, 12, 31));
    }

    @Test
    void dateGroundingForms() {
        assertThat(DateGrounding.appearsIn(LocalDate.of(2024, 3, 3), "signed on 3 March 2024")).isTrue();
        assertThat(DateGrounding.appearsIn(LocalDate.of(2023, 2, 1), "since 01.02.2023")).isTrue();
        assertThat(DateGrounding.appearsIn(LocalDate.of(2024, 5, 14), "in previous years")).isFalse();
    }

    @Test
    void documentSetHashMatchesSqlFormula() {
        SourceDocument a = new SourceDocument(1, "X", "a", "T", "a", "bbb", null);
        SourceDocument b = new SourceDocument(2, "X", "b", "T", "b", "aaa", null);
        assertThat(Hashing.documentSet(List.of(a, b))).isEqualTo(Hashing.sha256("aaa,bbb"));
    }
}
