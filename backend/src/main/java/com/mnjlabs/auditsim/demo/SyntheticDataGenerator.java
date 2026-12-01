package com.mnjlabs.auditsim.demo;

import com.mnjlabs.auditsim.extraction.Hashing;
import com.mnjlabs.auditsim.repository.FactRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates N synthetic files with a realistic mix so a run shows where work goes at scale:
 * most files are decided from structured facts, a few percent need text, a fraction of those need the model.
 * Deterministic (seeded) — the same N always gives the same data.
 */
@Component
public class SyntheticDataGenerator {

    private static final Logger log = LoggerFactory.getLogger(SyntheticDataGenerator.class);
    private static final String[] COMPANIES = {"Alon Systems Ltd.", "Beit Shemesh Metals Ltd.", "Dolev Foods Ltd.",
            "Eshkol Logistics Ltd.", "Hermon Software Ltd.", "Kinneret Textiles Ltd.", "Lahav Energy Ltd.",
            "Modiin Retail Ltd.", "Nitzan Agro Ltd.", "Rimon Media Ltd."};
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July",
            "August", "September", "October", "November", "December"};
    private static final String[] FILLER = {
            "Summary of business account activity. Monthly balances were positive.",
            "Lease of business premises for 24 months. Rent is paid quarterly.",
            "List of suppliers and payment terms for the fiscal year.",
            "Correspondence regarding the submission schedule of annual statements."};

    public record Summary(int files, int structuredFields, int documents, int facts, long millis) {
    }

    private final JdbcTemplate jdbc;
    private final FactRepository facts;

    public SyntheticDataGenerator(JdbcTemplate jdbc, FactRepository facts) {
        this.jdbc = jdbc;
        this.facts = facts;
    }

    public Summary generate(int count) {
        long start = System.currentTimeMillis();
        Random rnd = new Random(42);
        Integer existing = jdbc.queryForObject("SELECT count(*) FROM tax_file WHERE id LIKE 'S%'", Integer.class);
        int offset = existing != null ? existing : 0;
        List<Object[]> fileRows = new ArrayList<>();
        List<Object[]> fieldRows = new ArrayList<>();
        List<Object[]> docRows = new ArrayList<>();

        for (int i = 0; i < count; i++) {
            String id = String.format("S%07d", offset + i + 1);
            fileRows.add(new Object[]{id, "Synthetic file " + id});
            double t = Math.exp(15.5 + rnd.nextGaussian());                 // median ≈ 5.4M ₪
            boolean verified = rnd.nextDouble() < 0.95;
            fieldRows.add(new Object[]{id, DemoSeeder.FIN, DemoSeeder.TURNOVER, BigDecimal.valueOf(Math.round(t)), null,
                    "2025", null, null, false, verified});

            String company = COMPANIES[rnd.nextInt(COMPANIES.length)];
            double r = rnd.nextDouble();
            LocalDate from = LocalDate.of(2010 + rnd.nextInt(16), 1 + rnd.nextInt(12), 1);
            if (r < 0.55) {            // registry record (authoritative)
                LocalDate to = rnd.nextDouble() < 0.3 ? from.plusYears(1 + rnd.nextInt(5)) : null;
                fieldRows.add(new Object[]{id, DemoSeeder.REL, DemoSeeder.IP, null, company, null, Date.valueOf(from),
                        to != null ? Date.valueOf(to) : null, false, true});
            } else if (r < 0.75) {     // registry says none
                fieldRows.add(new Object[]{id, DemoSeeder.REL, DemoSeeder.IP, null, null, null, null, null, true, true});
            } else if (r < 0.88) {     // text with a numeric date → text rules decide (no AI)
                doc(docRows, id, "Board minutes", String.format("It was recorded that the file owner holds %d%% of %s since %02d.%02d.%d.",
                        5 + rnd.nextInt(40), company, from.getDayOfMonth(), from.getMonthValue(), from.getYear()));
            } else if (r < 0.91) {     // date only in prose → text rule finds the holding, model reads the date
                doc(docRows, id, "Share transfer note", String.format(
                        "Following the share transfer agreement signed on %d %s %d, the file owner holds %d%% of %s.",
                        from.getDayOfMonth(), MONTHS[from.getMonthValue() - 1], from.getYear(), 5 + rnd.nextInt(40), company));
            } else if (r < 0.93) {     // paraphrase, no keyword → only vector search finds it, model extracts
                doc(docRows, id, "Investment note", String.format(
                        "Since %d the file owner has owned a third of %s and still does today.", from.getYear(), company));
            } else if (r < 0.97) {     // statement without any date → stays UNRESOLVED, model NOT called (gate)
                doc(docRows, id, "Accountant letter", "In previous years the file owner was an interested party in " + company + ".");
            }                          // else: no evidence at all
            int fillers = 1 + rnd.nextInt(3);
            for (int k = 0; k < fillers; k++) {
                doc(docRows, id, "Document " + (k + 1), FILLER[rnd.nextInt(FILLER.length)] + " Ref " + id + "-" + k + ".");
            }
        }
        jdbc.batchUpdate("INSERT INTO tax_file (id, display_name) VALUES (?, ?)", fileRows);
        jdbc.batchUpdate("INSERT INTO structured_field (file_id, screen, field, value_num, value_text, period, valid_from, "
                + "valid_to, negated, verified) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", fieldRows);
        jdbc.batchUpdate("INSERT INTO document (file_id, title, doc_type, content, content_hash, received_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)", docRows);
        int synced = facts.syncStructured();
        long ms = System.currentTimeMillis() - start;
        log.info("Generated {} synthetic files ({} fields, {} docs, {} structured facts) in {} ms",
                count, fieldRows.size(), docRows.size(), synced, ms);
        return new Summary(count, fieldRows.size(), docRows.size(), synced, ms);
    }

    private static void doc(List<Object[]> rows, String fileId, String title, String content) {
        rows.add(new Object[]{fileId, title, "GENERATED", content, Hashing.sha256(content), Date.valueOf(LocalDate.of(2025, 6, 1))});
    }
}
