-- ============================================================================================
-- Source data (what exists today in the file system): files, file screens, documents.
-- ============================================================================================
CREATE TABLE tax_file (
    id           varchar(20)  PRIMARY KEY,
    display_name varchar(200) NOT NULL,
    created_at   timestamptz  NOT NULL DEFAULT now()
);

-- One row per field on a file screen ("structured field").
CREATE TABLE structured_field (
    id          bigserial     PRIMARY KEY,
    file_id     varchar(20)   NOT NULL REFERENCES tax_file (id) ON DELETE CASCADE,
    screen      varchar(100)  NOT NULL,
    field       varchar(100)  NOT NULL,
    value_num   numeric(18,2),
    value_text  varchar(1000),
    period      varchar(20),
    valid_from  date,
    valid_to    date,
    negated     boolean       NOT NULL DEFAULT false,  -- authoritative "none" (e.g. registry: no holdings)
    verified    boolean       NOT NULL DEFAULT false,
    updated_at  timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX idx_structured_field_file ON structured_field (file_id);

CREATE TABLE document (
    id           bigserial    PRIMARY KEY,
    file_id      varchar(20)  NOT NULL REFERENCES tax_file (id) ON DELETE CASCADE,
    title        varchar(300) NOT NULL,
    doc_type     varchar(50)  NOT NULL,
    content      text         NOT NULL,
    content_hash char(64)     NOT NULL,
    received_at  date
);
CREATE INDEX idx_document_file ON document (file_id);

-- Which screen/field feeds which fact type. Data, not code: a new structured source = a new row.
CREATE TABLE field_mapping (
    screen    varchar(100) NOT NULL,
    field     varchar(100) NOT NULL,
    fact_type varchar(50)  NOT NULL,
    PRIMARY KEY (screen, field)
);

-- ============================================================================================
-- Fact Store: every fact the engine reasons over, with provenance. Extracted once, reused by all checks.
-- ============================================================================================
CREATE TABLE fact (
    id                bigserial     PRIMARY KEY,
    file_id           varchar(20)   NOT NULL REFERENCES tax_file (id) ON DELETE CASCADE,
    fact_type         varchar(50)   NOT NULL,
    period            varchar(20),
    value_num         numeric(18,2),
    value_text        varchar(1000),
    valid_from        date,
    valid_to          date,
    negated           boolean       NOT NULL DEFAULT false,
    method            varchar(20)   NOT NULL,          -- STRUCTURED | TEXT_RULE | MODEL | AUDITOR
    verified          boolean       NOT NULL DEFAULT false,
    confidence        numeric(4,3)  NOT NULL,
    source_ref        varchar(300)  NOT NULL,          -- "screen/field" | "document:<id>" | "auditor:<name>"
    document_id       bigint        REFERENCES document (id) ON DELETE CASCADE,
    quote             text,
    extractor_version varchar(50)   NOT NULL,
    basis_hash        char(64)      NOT NULL,          -- what the fact was derived from (doc-set hash / field row hash)
    created_at        timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX idx_fact_file_type ON fact (file_id, fact_type);
CREATE UNIQUE INDEX ux_fact_structured ON fact (file_id, fact_type, source_ref, basis_hash) WHERE method = 'STRUCTURED';

-- Cache of extraction WORK (including "searched, found nothing"), so it is never repeated for the same inputs.
CREATE TABLE extraction_attempt (
    file_id           varchar(20)  NOT NULL REFERENCES tax_file (id) ON DELETE CASCADE,
    fact_type         varchar(50)  NOT NULL,
    extractor         varchar(20)  NOT NULL,           -- TEXT_RULE | MODEL
    extractor_version varchar(50)  NOT NULL,
    basis_hash        char(64)     NOT NULL,           -- hash of the file's document set at extraction time
    outcome           varchar(20)  NOT NULL,           -- FOUND | NOT_FOUND | REJECTED
    detail            varchar(1000),
    prompt_tokens     integer      NOT NULL DEFAULT 0,
    completion_tokens integer      NOT NULL DEFAULT 0,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (file_id, fact_type, extractor, extractor_version, basis_hash)
);

-- ============================================================================================
-- Checks (declarative, immutable versions), runs and results.
-- ============================================================================================
CREATE TABLE check_definition (
    id         bigserial    PRIMARY KEY,
    check_key  varchar(100) NOT NULL,
    version    integer      NOT NULL,
    name       varchar(300) NOT NULL,
    definition jsonb        NOT NULL,
    created_by varchar(100) NOT NULL,
    created_at timestamptz  NOT NULL DEFAULT now(),
    UNIQUE (check_key, version)
);

CREATE TABLE check_run (
    id          bigserial    PRIMARY KEY,
    check_id    bigint       NOT NULL REFERENCES check_definition (id),
    status      varchar(20)  NOT NULL,                 -- RUNNING | COMPLETED | FAILED
    started_at  timestamptz  NOT NULL DEFAULT now(),
    finished_at timestamptz,
    stats       jsonb
);

CREATE TABLE check_result (
    run_id       bigint       NOT NULL REFERENCES check_run (id) ON DELETE CASCADE,
    file_id      varchar(20)  NOT NULL REFERENCES tax_file (id) ON DELETE CASCADE,
    outcome      varchar(20)  NOT NULL,                -- MATCH | NO_MATCH | UNRESOLVED
    needs_review boolean      NOT NULL,
    conditions   jsonb        NOT NULL,
    PRIMARY KEY (run_id, file_id)
);
CREATE INDEX idx_check_result_outcome ON check_result (run_id, outcome);

INSERT INTO field_mapping (screen, field, fact_type) VALUES
    ('FINANCIALS', 'VERIFIED_TURNOVER', 'TURNOVER'),
    ('RELATIONS',  'INTERESTED_PARTY_IN', 'INTERESTED_PARTY');
