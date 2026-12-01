package com.mnjlabs.auditsim.repository;

import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/** Cache of extraction work keyed by (file, fact type, extractor, extractor version, document-set hash). */
@Repository
public class AttemptRepository {

    public record Attempt(String outcome, String detail, int promptTokens, int completionTokens) {
    }

    private final JdbcClient jdbc;

    public AttemptRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Attempt> find(String fileId, FactType type, Method extractor, String version, String basisHash) {
        return jdbc.sql("SELECT outcome, detail, prompt_tokens, completion_tokens FROM extraction_attempt "
                        + "WHERE file_id = :f AND fact_type = :t AND extractor = :e AND extractor_version = :v AND basis_hash = :b")
                .param("f", fileId).param("t", type.name()).param("e", extractor.name()).param("v", version).param("b", basisHash)
                .query((rs, i) -> new Attempt(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4)))
                .optional();
    }

    public void save(String fileId, FactType type, Method extractor, String version, String basisHash, String outcome,
                     String detail, int promptTokens, int completionTokens) {
        jdbc.sql("INSERT INTO extraction_attempt (file_id, fact_type, extractor, extractor_version, basis_hash, outcome, detail, "
                        + "prompt_tokens, completion_tokens) VALUES (:f, :t, :e, :v, :b, :o, :d, :pt, :ct) "
                        + "ON CONFLICT (file_id, fact_type, extractor, extractor_version, basis_hash) "
                        + "DO UPDATE SET outcome = EXCLUDED.outcome, detail = EXCLUDED.detail, created_at = now()")
                .param("f", fileId).param("t", type.name()).param("e", extractor.name()).param("v", version)
                .param("b", basisHash).param("o", outcome)
                .param("d", detail != null && detail.length() > 1000 ? detail.substring(0, 1000) : detail)
                .param("pt", promptTokens).param("ct", completionTokens).update();
    }
}
