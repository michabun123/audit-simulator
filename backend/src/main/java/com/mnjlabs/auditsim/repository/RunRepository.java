package com.mnjlabs.auditsim.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnjlabs.auditsim.domain.Outcome;
import com.mnjlabs.auditsim.engine.ConditionResult;
import com.mnjlabs.auditsim.engine.FileResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Repository
public class RunRepository {

    public record RunRow(long id, long checkId, String status, Instant startedAt, Instant finishedAt, JsonNode stats) {
    }

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final ObjectMapper json;

    public RunRepository(JdbcClient jdbc, JdbcTemplate template, ObjectMapper json) {
        this.jdbc = jdbc;
        this.template = template;
        this.json = json;
    }

    public long start(long checkId) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO check_run (check_id, status) VALUES (:c, 'RUNNING')").param("c", checkId).update(kh, "id");
        return Objects.requireNonNull(kh.getKey()).longValue();
    }

    public void finish(long runId, String status, Object stats) {
        jdbc.sql("UPDATE check_run SET status = :s, finished_at = now(), stats = CAST(:st AS jsonb) WHERE id = :id")
                .param("s", status).param("st", write(stats)).param("id", runId).update();
    }

    /** JDBC batch insert — one round trip per page of files. */
    public void insertResults(long runId, List<FileResult> results) {
        template.batchUpdate("INSERT INTO check_result (run_id, file_id, outcome, needs_review, conditions) "
                        + "VALUES (?, ?, ?, ?, CAST(? AS jsonb))", results, 500,
                (ps, r) -> {
                    ps.setLong(1, runId);
                    ps.setString(2, r.fileId());
                    ps.setString(3, r.outcome().name());
                    ps.setBoolean(4, r.needsReview());
                    ps.setString(5, write(r.conditions()));
                });
    }

    public Optional<RunRow> find(long runId) {
        return jdbc.sql("SELECT id, check_id, status, started_at, finished_at, stats FROM check_run WHERE id = :id")
                .param("id", runId).query((rs, i) -> row(rs)).optional();
    }

    public List<RunRow> recent(int limit) {
        return jdbc.sql("SELECT id, check_id, status, started_at, finished_at, stats FROM check_run ORDER BY id DESC LIMIT :l")
                .param("l", limit).query((rs, i) -> row(rs)).list();
    }

    public List<FileResult> results(long runId, Outcome outcome, Boolean needsReview, int offset, int limit) {
        StringBuilder sql = new StringBuilder("SELECT file_id, outcome, needs_review, conditions FROM check_result WHERE run_id = :r");
        if (outcome != null) {
            sql.append(" AND outcome = :o");
        }
        if (needsReview != null) {
            sql.append(" AND needs_review = :nr");
        }
        sql.append(" ORDER BY file_id OFFSET :off LIMIT :lim");
        var spec = jdbc.sql(sql.toString()).param("r", runId).param("off", offset).param("lim", limit);
        if (outcome != null) {
            spec = spec.param("o", outcome.name());
        }
        if (needsReview != null) {
            spec = spec.param("nr", needsReview);
        }
        return spec.query((rs, i) -> new FileResult(rs.getString(1), Outcome.valueOf(rs.getString(2)), rs.getBoolean(3),
                readConditions(rs.getString(4)))).list();
    }

    public long countResults(long runId, Outcome outcome, Boolean needsReview) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM check_result WHERE run_id = :r");
        if (outcome != null) {
            sql.append(" AND outcome = :o");
        }
        if (needsReview != null) {
            sql.append(" AND needs_review = :nr");
        }
        var spec = jdbc.sql(sql.toString()).param("r", runId);
        if (outcome != null) {
            spec = spec.param("o", outcome.name());
        }
        if (needsReview != null) {
            spec = spec.param("nr", needsReview);
        }
        return spec.query(Long.class).single();
    }

    public Optional<FileResult> result(long runId, String fileId) {
        return jdbc.sql("SELECT file_id, outcome, needs_review, conditions FROM check_result WHERE run_id = :r AND file_id = :f")
                .param("r", runId).param("f", fileId)
                .query((rs, i) -> new FileResult(rs.getString(1), Outcome.valueOf(rs.getString(2)), rs.getBoolean(3),
                        readConditions(rs.getString(4)))).optional();
    }

    private RunRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        OffsetDateTime fin = rs.getObject("finished_at", OffsetDateTime.class);
        String stats = rs.getString("stats");
        try {
            return new RunRow(rs.getLong("id"), rs.getLong("check_id"), rs.getString("status"),
                    rs.getObject("started_at", OffsetDateTime.class).toInstant(), fin != null ? fin.toInstant() : null,
                    stats != null ? json.readTree(stats) : null);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<ConditionResult> readConditions(String s) {
        try {
            return json.readValue(s, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt result", e);
        }
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
