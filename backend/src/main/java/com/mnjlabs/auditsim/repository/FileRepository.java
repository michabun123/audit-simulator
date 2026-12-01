package com.mnjlabs.auditsim.repository;

import com.mnjlabs.auditsim.domain.SourceDocument;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class FileRepository {

    public record FileRow(String id, String displayName) {
    }

    public record FieldRow(long id, String screen, String field, BigDecimal valueNum, String valueText, String period,
                           LocalDate validFrom, LocalDate validTo, boolean negated, boolean verified) {
    }

    private final JdbcClient jdbc;

    public FileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM tax_file").query(Long.class).single();
    }

    /** Keyset pagination over file ids — stable and index-only, fine for millions of rows. */
    public List<String> idsAfter(String afterId, int limit) {
        return jdbc.sql("SELECT id FROM tax_file WHERE id > :after ORDER BY id LIMIT :limit")
                .param("after", afterId).param("limit", limit).query(String.class).list();
    }

    public Optional<FileRow> find(String id) {
        return jdbc.sql("SELECT id, display_name FROM tax_file WHERE id = :id").param("id", id)
                .query((rs, i) -> new FileRow(rs.getString(1), rs.getString(2))).optional();
    }

    public List<FileRow> list(int limit) {
        return jdbc.sql("SELECT id, display_name FROM tax_file ORDER BY id LIMIT :limit").param("limit", limit)
                .query((rs, i) -> new FileRow(rs.getString(1), rs.getString(2))).list();
    }

    public List<FieldRow> fields(String fileId) {
        return jdbc.sql("SELECT id, screen, field, value_num, value_text, period, valid_from, valid_to, negated, verified "
                        + "FROM structured_field WHERE file_id = :id ORDER BY screen, field")
                .param("id", fileId)
                .query((rs, i) -> new FieldRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class), rs.getObject(8, LocalDate.class),
                        rs.getBoolean(9), rs.getBoolean(10)))
                .list();
    }

    public List<SourceDocument> documents(String fileId) {
        return jdbc.sql("SELECT id, file_id, title, doc_type, content, content_hash, received_at FROM document "
                        + "WHERE file_id = :id ORDER BY id")
                .param("id", fileId)
                .query((rs, i) -> new SourceDocument(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class)))
                .list();
    }

    public Optional<SourceDocument> document(long id) {
        return jdbc.sql("SELECT id, file_id, title, doc_type, content, content_hash, received_at FROM document WHERE id = :id")
                .param("id", id)
                .query((rs, i) -> new SourceDocument(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, LocalDate.class)))
                .optional();
    }

    /**
     * Current document-set hash per file, computed in SQL (same formula as {@code DocumentSetHash}).
     * Files without documents are absent from the map.
     */
    public Map<String, String> documentSetHashes(Collection<String> fileIds) {
        Map<String, String> out = new HashMap<>();
        if (fileIds.isEmpty()) {
            return out;
        }
        jdbc.sql("SELECT file_id, encode(sha256(convert_to(string_agg(content_hash, ',' ORDER BY content_hash), 'UTF8')), 'hex') "
                        + "FROM document WHERE file_id IN (:ids) GROUP BY file_id")
                .param("ids", fileIds)
                .query(rs -> {
                    out.put(rs.getString(1), rs.getString(2));
                });
        return out;
    }

    public void insertFile(String id, String name) {
        jdbc.sql("INSERT INTO tax_file (id, display_name) VALUES (:id, :name)").param("id", id).param("name", name).update();
    }

    public void insertField(String fileId, String screen, String field, BigDecimal num, String text, String period,
                            LocalDate from, LocalDate to, boolean negated, boolean verified) {
        jdbc.sql("INSERT INTO structured_field (file_id, screen, field, value_num, value_text, period, valid_from, valid_to, "
                        + "negated, verified) VALUES (:f, :s, :fl, :n, :t, :p, :from, :to, :neg, :ver)")
                .param("f", fileId).param("s", screen).param("fl", field).param("n", num).param("t", text).param("p", period)
                .param("from", from != null ? Date.valueOf(from) : null).param("to", to != null ? Date.valueOf(to) : null)
                .param("neg", negated).param("ver", verified).update();
    }

    public void insertDocument(String fileId, String title, String type, String content, String hash, LocalDate received) {
        jdbc.sql("INSERT INTO document (file_id, title, doc_type, content, content_hash, received_at) "
                        + "VALUES (:f, :t, :ty, :c, :h, :r)")
                .param("f", fileId).param("t", title).param("ty", type).param("c", content).param("h", hash)
                .param("r", received != null ? Date.valueOf(received) : null).update();
    }
}
