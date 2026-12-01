package com.mnjlabs.auditsim.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mnjlabs.auditsim.check.CheckDefinition;
import org.springframework.jdbc.core.RowMapper;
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
public class CheckRepository {

    public record StoredCheck(long id, String checkKey, int version, String name, CheckDefinition definition,
                              String createdBy, Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final RowMapper<StoredCheck> mapper;

    public CheckRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.mapper = (rs, i) -> new StoredCheck(rs.getLong("id"), rs.getString("check_key"), rs.getInt("version"),
                rs.getString("name"), read(rs.getString("definition")), rs.getString("created_by"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    public Optional<StoredCheck> findById(long id) {
        return jdbc.sql("SELECT * FROM check_definition WHERE id = :id").param("id", id).query(mapper).optional();
    }

    public Optional<StoredCheck> findLatest(String key) {
        return jdbc.sql("SELECT * FROM check_definition WHERE check_key = :k ORDER BY version DESC LIMIT 1")
                .param("k", key).query(mapper).optional();
    }

    public List<StoredCheck> findAll() {
        return jdbc.sql("SELECT * FROM check_definition ORDER BY check_key, version DESC").query(mapper).list();
    }

    public long insert(String key, int version, CheckDefinition def, String createdBy) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO check_definition (check_key, version, name, definition, created_by) "
                        + "VALUES (:k, :v, :n, CAST(:d AS jsonb), :by)")
                .param("k", key).param("v", version).param("n", def.name()).param("d", write(def)).param("by", createdBy)
                .update(kh, "id");
        return Objects.requireNonNull(kh.getKey()).longValue();
    }

    private CheckDefinition read(String s) {
        try {
            return json.readValue(s, CheckDefinition.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt check definition", e);
        }
    }

    private String write(CheckDefinition d) {
        try {
            return json.writeValueAsString(d);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot serialise check definition", e);
        }
    }
}
