package com.mnjlabs.auditsim.repository;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Repository
public class FactRepository {

    private static final String COLUMNS = "id, file_id, fact_type, period, value_num, value_text, valid_from, valid_to, "
            + "negated, method, verified, confidence, source_ref, document_id, quote, extractor_version, basis_hash";

    static final RowMapper<Fact> MAPPER = (rs, i) -> new Fact(
            rs.getLong("id"), rs.getString("file_id"), FactType.valueOf(rs.getString("fact_type")), rs.getString("period"),
            rs.getBigDecimal("value_num"), rs.getString("value_text"),
            rs.getObject("valid_from", java.time.LocalDate.class), rs.getObject("valid_to", java.time.LocalDate.class),
            rs.getBoolean("negated"), Method.valueOf(rs.getString("method")), rs.getBoolean("verified"),
            rs.getDouble("confidence"), rs.getString("source_ref"), (Long) rs.getObject("document_id"),
            rs.getString("quote"), rs.getString("extractor_version"), rs.getString("basis_hash"));

    private final JdbcClient jdbc;

    public FactRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, List<Fact>> findForFiles(Collection<String> fileIds, Set<FactType> types) {
        if (fileIds.isEmpty()) {
            return Map.of();
        }
        List<Fact> facts = jdbc.sql("SELECT " + COLUMNS + " FROM fact WHERE file_id IN (:ids) AND fact_type IN (:types) ORDER BY id")
                .param("ids", fileIds)
                .param("types", types.stream().map(Enum::name).toList())
                .query(MAPPER).list();
        Map<String, List<Fact>> byFile = new HashMap<>();
        facts.forEach(f -> byFile.computeIfAbsent(f.fileId(), k -> new java.util.ArrayList<>()).add(f));
        return byFile;
    }

    public List<Fact> findForFile(String fileId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM fact WHERE file_id = :id ORDER BY id").param("id", fileId).query(MAPPER).list();
    }

    public Fact findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM fact WHERE id = :id").param("id", id).query(MAPPER).optional().orElse(null);
    }

    public long insert(Fact f) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO fact (file_id, fact_type, period, value_num, value_text, valid_from, valid_to, negated, method,
                                  verified, confidence, source_ref, document_id, quote, extractor_version, basis_hash)
                VALUES (:fileId, :type, :period, :num, :text, :from, :to, :negated, :method, :verified, :confidence,
                        :sourceRef, :documentId, :quote, :version, :basis)""")
                .param("fileId", f.fileId()).param("type", f.factType().name()).param("period", f.period())
                .param("num", f.valueNum()).param("text", f.valueText())
                .param("from", f.validFrom() != null ? Date.valueOf(f.validFrom()) : null)
                .param("to", f.validTo() != null ? Date.valueOf(f.validTo()) : null)
                .param("negated", f.negated()).param("method", f.method().name()).param("verified", f.verified())
                .param("confidence", f.confidence()).param("sourceRef", f.sourceRef()).param("documentId", f.documentId())
                .param("quote", f.quote()).param("version", f.extractorVersion()).param("basis", f.basisHash())
                .update(kh, "id");
        return Objects.requireNonNull(kh.getKey()).longValue();
    }

    /**
     * Set-based sync of screen fields into the fact store via field_mapping: new/changed fields become facts,
     * facts of fields that changed or disappeared are removed. One statement each, for any number of files.
     */
    public int syncStructured() {
        String basis = "encode(sha256(convert_to(concat_ws('|', sf.id, sf.value_num, sf.value_text, sf.period, "
                + "sf.valid_from, sf.valid_to, sf.negated, sf.verified), 'UTF8')), 'hex')";
        jdbc.sql("DELETE FROM fact f WHERE f.method = 'STRUCTURED' AND NOT EXISTS ("
                + " SELECT 1 FROM structured_field sf JOIN field_mapping m ON m.screen = sf.screen AND m.field = sf.field"
                + " WHERE sf.file_id = f.file_id AND f.source_ref = sf.screen || '/' || sf.field || '#' || sf.id"
                + " AND f.basis_hash = " + basis + ")").update();
        return jdbc.sql("INSERT INTO fact (file_id, fact_type, period, value_num, value_text, valid_from, valid_to, negated,"
                + " method, verified, confidence, source_ref, extractor_version, basis_hash)"
                + " SELECT sf.file_id, m.fact_type, sf.period, sf.value_num, sf.value_text, sf.valid_from, sf.valid_to,"
                + " sf.negated, 'STRUCTURED', sf.verified, 1.0, sf.screen || '/' || sf.field || '#' || sf.id, 'structured-1', " + basis
                + " FROM structured_field sf JOIN field_mapping m ON m.screen = sf.screen AND m.field = sf.field"
                + " ON CONFLICT (file_id, fact_type, source_ref, basis_hash) WHERE method = 'STRUCTURED' DO NOTHING").update();
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM fact").query(Long.class).single();
    }
}
