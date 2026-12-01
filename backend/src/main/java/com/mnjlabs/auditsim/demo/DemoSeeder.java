package com.mnjlabs.auditsim.demo;

import com.mnjlabs.auditsim.check.CheckDefinition;
import com.mnjlabs.auditsim.check.CheckDefinition.Condition;
import com.mnjlabs.auditsim.check.CheckDefinition.Escalation;
import com.mnjlabs.auditsim.check.CheckDefinition.Logic;
import com.mnjlabs.auditsim.check.CheckDefinition.Operator;
import com.mnjlabs.auditsim.config.AuditProperties;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.extraction.Hashing;
import com.mnjlabs.auditsim.repository.FactRepository;
import com.mnjlabs.auditsim.repository.FileRepository;
import com.mnjlabs.auditsim.service.CheckService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Seeds the fictional files from the assignment (A, B, C) plus four extra illustrative cases (D–G),
 * and the example check as version 1. All names and data are invented.
 */
@Component
public class DemoSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoSeeder.class);

    public static final String CHECK_KEY = "TURNOVER_AND_INTERESTED_PARTY";
    static final String FIN = "FINANCIALS";
    static final String TURNOVER = "VERIFIED_TURNOVER";
    static final String REL = "RELATIONS";
    static final String IP = "INTERESTED_PARTY_IN";

    private final FileRepository files;
    private final FactRepository facts;
    private final CheckService checks;
    private final TransactionTemplate tx;
    private final boolean enabled;

    public DemoSeeder(FileRepository files, FactRepository facts, CheckService checks, TransactionTemplate tx,
                      AuditProperties props) {
        this.files = files;
        this.facts = facts;
        this.checks = checks;
        this.tx = tx;
        this.enabled = props.demo().seedOnStartup();
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled || files.count() > 0) {
            return;
        }
        tx.executeWithoutResult(s -> seed());
        log.info("Seeded demo files A–G and check {} v1", CHECK_KEY);
    }

    void seed() {
        // A — everything is in structured screens.
        file("A", "File A — structured evidence for both conditions");
        turnover("A", 12_000_000, true);
        files.insertField("A", REL, IP, null, "Carmel Logistics Ltd.", null, LocalDate.of(2019, 4, 1), null, false, true);
        doc("A", "Annual report 2025", "REPORT", """
                Annual report 2025.

                Revenue grew in all regions. The business employs 48 people and operates two warehouses.""");

        // B — interested party only in free text, no clear date.
        file("B", "File B — interested party stated in text without a date");
        turnover("B", 12_000_000, true);
        doc("B", "Accountant letter", "LETTER", """
                Date: 14.05.2024

                To the Assessing Officer,
                Re: annual statements of the file owner.

                In previous years the file owner was an interested party in Galil Trading Ltd. The current involvement \
                of the owner in that company is not described in this letter.

                Sincerely, the representing accountant.""");
        doc("B", "Bank statement summary", "STATEMENT", """
                Summary of business account activity for 2025. Monthly balances were positive throughout the year.""");

        // C — turnover below the threshold; many documents, links to companies never verified.
        file("C", "File C — turnover below threshold, many unverified documents");
        turnover("C", 8_000_000, true);
        doc("C", "Board minutes 2023", "MINUTES", """
                Minutes of the board meeting.

                At the meeting held on 12.02.2023 it was recorded that the file owner holds 25% of Sharon Foods Ltd. \
                since 01.02.2023.""");
        doc("C", "Correspondence", "LETTER", "The owner mentioned business contacts with Hadar Tech Ltd. regarding supplies.");
        doc("C", "Supplier list", "LIST", "Suppliers: Ofek Packaging Ltd., Tavor Print Ltd., Gilboa Transport Ltd.");
        doc("C", "Lease agreement", "CONTRACT", "Lease of a warehouse for 36 months starting 01.03.2024.");
        doc("C", "Media clipping", "MEDIA", "A news item describes the owner as a director of Yarden Media Ltd.");

        // D (extra) — the date is written in prose, which the text rules cannot parse; the model step can.
        file("D", "File D (extra) — date only in prose: model step");
        turnover("D", 15_000_000, true);
        doc("D", "Share transfer note", "NOTE", """
                Share transfer note.

                Following the share transfer agreement signed on 3 March 2024, the file owner holds 30% of \
                Negev Steel Ltd. and this holding remained unchanged through the end of 2025.""");

        // E (extra) — turnover exists but is not verified: never treated as proof.
        file("E", "File E (extra) — turnover not verified");
        turnover("E", 11_000_000, false);
        files.insertField("E", REL, IP, null, "Arava Energy Ltd.", null, LocalDate.of(2020, 1, 1), null, false, true);

        // F (extra) — authoritative registry says "no holdings": a proven FALSE, not an UNKNOWN.
        file("F", "File F (extra) — registry: no interested-party holdings");
        turnover("F", 20_000_000, true);
        files.insertField("F", REL, IP, null, null, null, null, null, true, true);

        // G (extra) — paraphrase with no keyword ("has owned a third of"): text rules find nothing,
        // MongoDB vector search finds the passage, the model extracts it.
        file("G", "File G (extra) — paraphrase without keywords: vector search + model");
        turnover("G", 13_000_000, true);
        doc("G", "Family business note", "NOTE", """
                Notes on the owner's investments.

                Since 2019 the file owner has owned a third of Arava Solar Ltd. and still does today.""");

        facts.syncStructured();
        checks.save(CHECK_KEY, exampleCheck(10_000_000), "demo-seeder");
    }

    public static CheckDefinition exampleCheck(long threshold) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("turnoverThreshold", threshold);
        return new CheckDefinition("Turnover 2025 above threshold AND interested party in another company on 31.12.2025",
                LocalDate.of(2025, 12, 31), params,
                List.of(new Condition("c1", FactType.TURNOVER, "2025", Operator.GT, "${turnoverThreshold}", true),
                        new Condition("c2", FactType.INTERESTED_PARTY, null, Operator.VALID_AT, "${asOf}", false)),
                Logic.AND, new Escalation(true, true));
    }

    private void file(String id, String name) {
        files.insertFile(id, name);
    }

    private void turnover(String id, long value, boolean verified) {
        files.insertField(id, FIN, TURNOVER, BigDecimal.valueOf(value), null, "2025", null, null, false, verified);
    }

    private void doc(String id, String title, String type, String content) {
        files.insertDocument(id, title, type, content, Hashing.sha256(content), LocalDate.of(2025, 6, 1));
    }
}
