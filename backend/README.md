# Audit Checks Simulator: backend

> **Data First, Rules First, AI only when it's absolutely necessary.**

A Spring Boot 3.5 service that runs declarative, versioned checks over every file. It answers each condition from
the cheapest source that can prove it, and uses a local model, through **Spring AI**, only when a deterministic
gate proves the model can change the outcome. All data is **fictional**.

Spring AI setup and copy-ready optimized call examples: [../docs/SPRING_AI_OPTIMIZATION.md](../docs/SPRING_AI_OPTIMIZATION.md).

---

## Contents
1. [Results on the assignment's files](#results-on-the-assignments-files)
2. [Architecture](#architecture)
3. [Defining and running a check](#defining-and-running-a-check)
4. [The three tiers](#the-three-tiers)
5. [Cost, performance and change (measured)](#cost-performance-and-change-measured)
6. [Tech stack](#tech-stack)
7. [Project structure](#project-structure)
8. [API reference](#api-reference)
9. [Database schema](#database-schema)
10. [Environment variables](#environment-variables)
11. [Running locally](#running-locally)
12. [Docker and Kubernetes](#docker-and-kubernetes)
13. [Tests](#tests)
14. [Troubleshooting](#troubleshooting)
15. [From prototype to production](#from-prototype-to-production)

---

## Results on the assignment's files

Check: *turnover 2025 > 10M ₪ **AND** interested party in another company on 31.12.2025*.

| File | c1 turnover | c2 interested party on 31.12.2025 | Outcome | AI? |
|---|---|---|---|---|
| **A** | TRUE: 12M, structured, verified | TRUE: structured record from 2019-04-01 | **MATCH** | no |
| **B** | TRUE | **UNKNOWN**: "was an interested party in Galil Trading Ltd.", **no date** (text rule) | **UNRESOLVED** | **no**: the gate proves no passage has a date |
| **C** | **FALSE**: 8M | SKIPPED: not needed | **NO_MATCH** | no; documents never read |
| D *(extra)* | TRUE | TRUE: "signed on 3 March 2024 … through the end of 2025" | MATCH, needs review | 1 call |
| E *(extra)* | **UNKNOWN**: 11M but not verified | TRUE | UNRESOLVED | no |
| F *(extra)* | TRUE | **FALSE**: registry "none" (authoritative) | NO_MATCH | no |
| G *(extra)* | TRUE | TRUE: "Since 2019 … has owned a third of Arava Solar Ltd.", becomes the conservative 2019-12-31 | MATCH, needs review | 1 call, after **Mongo vector search** |

**B, what is open:** turnover is above the threshold, and a text says the owner *was* an interested party. Whether that
held **on 31.12.2025** is not established. The auditor decides, and the decision becomes a verified fact.

## Architecture

```
Screens (structured fields) ─► field_mapping ─► Fact Store (PostgreSQL)  ◄── facts with provenance
Documents (PostgreSQL)  ────────────────────────────┐                        (source, method, verified, quote,
                                                    │                         extractor version, basis hash)
Check Registry (JSON, immutable versions, diff)     │
        │                                           ▼
Rule Engine — pages of 500 files, one fact query + one hash query per page, in-memory 3-valued logic,
              short-circuit, cheapest tier first, batch insert of results
        │ UNKNOWN and the outcome depends on it
        ├─► 2 RULES  TextRuleExtractor (company + since/from/until/as-of dates)       ← attempt cache
        └─► 3 AI     ModelExtractor
                     ├─ necessity gate (known statement & no date anywhere → stop; nothing relevant → stop)
                     ├─ PassageRetriever: lexical ∪ MongoDB $vectorSearch (file-scoped, lazy embeddings)
                     ├─ SpringAiModelClient: ChatClient + OllamaChatOptions(format=schema, temp 0, numPredict)
                     └─ EvidenceValidator: verbatim quote, company in source, dates written, conservative bounds
```

| Decision | Why | Trade-off |
|---|---|---|
| Fact Store between data and rules | A threshold change is a pure re-evaluation; extraction is never repeated | Freshness must be managed (basis hash + extractor version) |
| Three-valued logic | "Not enough evidence" is a result, not a guess | Auditors get a review queue |
| Necessity gate before every AI call | No tokens are spent where the model cannot change the outcome | Gate rules must be versioned (they are part of the cache key) |
| PostgreSQL = record, MongoDB = vector index | Relational facts and set-based SQL; Atlas `$vectorSearch` with per-file pre-filter | Two stores; Mongo is a derived index and can be rebuilt |
| Lazy, once-per-version embeddings | 41 chunks embedded for 222k documents | The first semantic search of a file waits for the index (≤ 5 s) |
| Model extracts, rules decide, validator gates | A small local model is safe to use | Paraphrases may be rejected (the safe failure) |

## Defining and running a check

```json
{
  "name": "Turnover 2025 above threshold AND interested party in another company on 31.12.2025",
  "asOf": "2025-12-31",
  "params": { "turnoverThreshold": 10000000 },
  "conditions": [
    { "id": "c1", "fact": "TURNOVER", "period": "2025", "op": "GT", "value": "${turnoverThreshold}", "requireVerified": true },
    { "id": "c2", "fact": "INTERESTED_PARTY", "op": "VALID_AT", "value": "${asOf}" }
  ],
  "logic": "AND",
  "escalation": { "allowText": true, "allowModel": true }
}
```
- **Save**: the check is compiled first; unknown parameters, wrong operators and duplicate ids produce `400` with a list of errors. It becomes the next immutable version, and the response contains the **diff** with `factsReusable`.
- **Run**: evaluates every file. `maxModelCalls` sets a budget (overflow is deferred, never guessed). `verifySample` recomputes a random sample without the cache.
- **Auditor**: sees per condition the status, explanation, value, method, verified flag, source and quote. For UNRESOLVED files the auditor records a decision, which becomes a verified AUDITOR fact reused by every check.

## The three tiers

| Tier | What | Cost | When |
|---|---|---|---|
| 1 · Data | structured facts via `field_mapping` (set-based SQL sync) | free | always |
| 2 · Rules | `TextRuleExtractor`: mention + company + numeric dates with keywords | ~free, deterministic | condition UNKNOWN **and** it matters |
| 3 · AI | `ModelExtractor`: gate → retrieval → Spring AI call → validation | ~250 tokens | still UNKNOWN **and** it matters **and** the gate says necessary **and** budget is left |

**Necessity gate**
- If the relationship is already known from text rules, the model could only add a date. If no passage naming the
  company contains any date expression, it is **not called** (file B).
- If nothing explicit was found, semantic discovery runs: lexical search plus MongoDB `$vectorSearch` over this
  file's chunks. If nothing reaches the relevance bar (0.85, calibrated), it is **not called**.

**Minimal request**
- A static system prompt that includes the question.
- The user message holds only `[n] sentence`: at most 3 sentence-window chunks, at most 900 characters, no labels.
- A 4-field JSON schema via `BeanOutputConverter`, evidence first.
- Temperature 0, `numPredict` 160, `num-ctx` 2048, `keep-alive` 30m.

**Validator** (deterministic, 0 extra tokens)
- The quote must be verbatim in a passage that was sent.
- The company must appear in that passage.
- Dates are graded by how precisely they are written: EXACT, MONTH or YEAR. MONTH and YEAR give conservative bounds ("since 2019" → from 2019-12-31).
- An inverted interval is dropped.

## Cost, performance and change (measured)

**Assignment files A–G** (qwen2.5:3b, CPU):

| Run | AI | Other work | Time |
|---|---|---|---|
| v1 (10M) | **2 calls (D, G), 528 tokens**; B: gate said not necessary | 3 text-rule runs; 1 vector search; 2 chunks embedded | ~12 s |
| v1 again | **0** | everything from the cache | ~13 ms |
| v2 (**7M**, threshold only) | **0** | 1 text-rule run (C only); shadow 7/7 identical | ~30 ms |

**Scale: 100,007 files**:

| Metric | Value |
|---|---|
| Conditions decided from structured data | 170,033 |
| Conditions skipped (not needed) | 19,150 |
| Text-rule extractions | 7,524 (7.5% of files) |
| **AI calls avoided by the gate** | **1,212** |
| AI calls (budget 20) / productive | 20 / 20 (22/22 including A–G) |
| Tokens per call | ~248 (≈176 in + 72 out) |
| Deferred to later runs (budget) | 2,414 |
| Chunks embedded / vector searches | 41 / 15 |
| Run time (single thread, laptop) | ~2.8 min |

**20 checks × 1M files, extrapolated**
- Rules are set-based and take minutes per check.
- About 2.4% of files need AI once per fact type. Facts are shared by every check that uses them, so a first full cycle is ≈ 25k calls ≈ 6M tokens, a few hours on one GPU.
- Later cycles only touch files whose documents or fields changed.
- A threshold change costs **0 AI calls**.

**Before relying on the cache:**
1. The diff says `factsReusable: true`.
2. Derived facts belong to the current document-set hash **and** the current extractor version.
3. "Skipped" is never stored as FALSE.
4. Shadow verification on a sample shows 0 mismatches.
5. Watch the UNKNOWN rate, rejections, deferrals and auditor overrides.

## Tech stack
| Layer | Choice |
|---|---|
| Runtime | Java 21, Spring Boot 3.5.16 (web, validation, JDBC, data-mongodb, actuator), virtual threads |
| AI | **Spring AI 1.1.8**: `ChatClient`, `OllamaChatOptions`, `BeanOutputConverter`, `EmbeddingModel`; Ollama with `qwen2.5:3b` and `nomic-embed-text` |
| System of record | PostgreSQL 16, Flyway, `JdbcClient`, JSONB for checks and results |
| Vector index | MongoDB Atlas Local 8.0 (`$vectorSearch`, HNSW cosine, `fileId` filter) |
| Tests | JUnit 5, AssertJ, Mockito, `@WebMvcTest`, **Testcontainers** (PostgreSQL + MongoDB Atlas Local) |

## Project structure
```
backend/src/main/java/com/mnjlabs/auditsim/
├── check/        CheckDefinition (DSL) · CheckCompiler · CompiledCheck · CheckDiff
├── config/       AuditProperties (validated) · WebConfig (CORS for the dev UI)
├── domain/       Fact (provenance) · FactType · Method · Truth · Outcome · SourceDocument
├── engine/       Logic3 · ConditionEvaluator · FileEvaluator (tiers, short-circuit) · RunContext · RunStats
├── extraction/   TextRuleExtractor · ModelExtractor (gate + minimal request) · SpringAiModelClient · ModelAnswer
│                 · PassageRetriever (lexical ∪ vector, RRF) · EvidenceValidator · DateGrounding
│                 · ExtractionService (attempt cache) · FactFreshness · Hashing · Sentences
├── vector/       Chunker (sentence windows) · VectorIndex (Mongo $vectorSearch) · VectorIndexInitializer
├── repository/   Fact · File · Attempt · Check · Run (JdbcClient, batch inserts, keyset paging)
├── service/      CheckService · RunService (paging, shadow verification) · FileService (auditor facts)
├── web/          REST controllers · DTOs · GlobalExceptionHandler (ProblemDetail)
└── demo/         DemoSeeder (files A–G + check v1) · SyntheticDataGenerator
```

## API reference
Base URL `http://localhost:8098`. Errors are RFC 7807 `ProblemDetail`.

### `GET /api/checks`
All versions.

### `POST /api/checks`
Saves v1, or the next version of an existing key.
```json
{ "checkKey": "TURNOVER_AND_INTERESTED_PARTY", "createdBy": "auditor-1", "definition": { "…": "see above" } }
```
Response `201`:
```json
{ "id": 2, "version": 2, "diffFromPrevious": { "changes": ["param turnoverThreshold: 10000000 → 7000000"],
  "factsReusable": true, "notes": ["facts reusable: re-evaluation is a pure rule recomputation; …"] } }
```

### `POST /api/checks/{id}/runs`
Request: `{ "maxModelCalls": 20, "verifySample": 7 }`.

Response (excerpt):
```json
{ "id": 1, "checkKey": "TURNOVER_AND_INTERESTED_PARTY", "checkVersion": 1, "status": "COMPLETED",
  "stats": { "files": 7, "outcomes": { "MATCH": 3, "NO_MATCH": 2, "UNRESOLVED": 2 },
             "conditionsDecidedFromStore": 9, "conditionsSkipped": 1, "textRuleRuns": 3, "textRuleCacheHits": 0,
             "modelNotNecessary": 1, "vectorSearches": 1, "vectorChunksEmbedded": 2,
             "modelCalls": 2, "modelCacheHits": 0, "modelSkippedBudget": 0, "modelRejected": 0,
             "promptTokens": 364, "completionTokens": 164, "contextChars": 253, "needsReview": 4,
             "shadowCompared": 0, "shadowMismatches": 0, "durationMs": 11783 } }
```

### `GET /api/runs?limit=20` · `GET /api/runs/{id}`

### `GET /api/runs/{id}/results?outcome=&needsReview=&offset=0&limit=50`
Each item:
```json
{ "fileId": "B", "outcome": "UNRESOLVED", "needsReview": true, "conditions": [
  { "id": "c2", "status": "UNKNOWN", "explanation": "mentioned without a date — cannot establish status on 2025-12-31",
    "method": "TEXT_RULE", "verified": false, "value": "Galil Trading Ltd.", "sourceRef": "document:2", "documentId": 2,
    "quote": "In previous years the file owner was an interested party in Galil Trading Ltd." } ] }
```

### `GET /api/runs/{id}/results/{fileId}`
One file's result.

### `GET /api/files?limit=50` · `GET /api/files/{id}`
`GET /api/files/{id}` returns the file's fields, documents and facts with provenance.

### `GET /api/documents/{id}`
Document text.

### `POST /api/files/{id}/auditor-facts`
```json
{ "factType": "INTERESTED_PARTY", "valueText": "Galil Trading Ltd.", "validFrom": "2021-01-01", "validTo": null,
  "negated": false, "auditor": "auditor-1", "note": "confirmed against registry extract" }
```

### `POST /api/demo/synthetic?count=100000`
Adds deterministic synthetic files.

### `GET /actuator/health`
Probes are at `/liveness` and `/readiness`.

## Database schema
**PostgreSQL** ([V1__init.sql](src/main/resources/db/migration/V1__init.sql)):

| Table | Purpose |
|---|---|
| `tax_file`, `structured_field`, `document` | source data (screens and documents) |
| `field_mapping` | screen/field → fact type (data, not code) |
| `fact` | Fact Store: value / validity / negated, `method`, `verified`, `confidence`, `source_ref`, `document_id`, `quote`, `extractor_version`, `basis_hash` |
| `extraction_attempt` | work cache: PK (file, fact type, extractor, version, document-set hash), outcome, tokens |
| `check_definition`, `check_run`, `check_result` | versions (JSONB), runs (stats JSONB), per-file results (evidence JSONB) |

**MongoDB** `auditsim.doc_chunks`:
```json
{ "_id": "<docId>:<hash12>:<ord>", "fileId": "G", "docId": 10, "title": "Family business note", "ord": 1,
  "text": "Since 2019 the file owner has owned a third of Arava Solar Ltd. and still does today.",
  "contentHash": "…", "embedding": [768 floats] }
```
Vector index `chunk_vector_idx`: `{ vector: embedding, 768, cosine }` plus `{ filter: fileId }`. It is created at startup.

## Environment variables
| Variable | Default | Controls |
|---|---|---|
| `SERVER_PORT` | `8098` | HTTP port |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5434/auditsim` / `auditsim` / `auditsim` | PostgreSQL |
| `MONGODB_URI` | `mongodb://localhost:27020/auditsim?directConnection=true` | vector index |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | model server |
| `MODEL_NAME` / `EMBEDDING_MODEL` | `qwen2.5:3b` / `nomic-embed-text` | models (both part of the cache keys) |
| `MODEL_ENABLED` | `true` | `false`: data + rules only |
| `VECTOR_ENABLED` / `VECTOR_MIN_SCORE` | `true` / `0.85` | semantic retrieval and its relevance bar |
| `DEFAULT_MAX_MODEL_CALLS` | `50` | per-run AI budget |
| `SEED_DEMO` | `true` | seed files A–G and check v1 into an empty database |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5176,http://localhost:8099` | dev UI origins |

## Running locally
```powershell
docker compose -f ../docker-compose.yml up -d postgres mongo
```
```powershell
mvn spring-boot:run
```
The API runs on http://localhost:8098; start the UI from `../frontend`.

## Docker and Kubernetes
```powershell
docker build -t audit-simulator-backend:1.0.0 .
```
The image is multi-stage (Maven → JRE 21) and runs as non-root user 10001. The root `docker-compose.yml` runs
postgres, mongo, backend and frontend; `../k8s/` has the namespace/config, postgres, mongo (Atlas Local, dev only),
ollama, backend and frontend.

## Tests
```powershell
mvn test
```
There are **43 tests**:
- **Three-valued logic** and every condition rule.
- **Tiers and short-circuit** (C reads nothing; text rules before AI).
- **Text rules** and the **validator**: header date dropped, non-verbatim quote rejected, conservative year/month bounds, inverted interval.
- **Necessity gate**: B not called, D only the dated chunk, nothing relevant, budget deferral, hard context cap.
- **Spring AI** `BeanOutputConverter` schema order and parsing.
- **Compiler and diff**; **web validation**.
- **`AssignmentScenarioIntegrationTest`** on real **PostgreSQL + MongoDB Atlas Local** (Testcontainers), with stub chat and embedding models:
  - A–G outcomes;
  - AI called only for D and G, never B;
  - only G's chunks are embedded;
  - the rerun costs 0 calls;
  - the 7M threshold re-extracts only C;
  - shadow verification shows 0 mismatches.

## Troubleshooting
| Symptom | Cause / fix |
|---|---|
| `modelSkippedDisabled` > 0 | Ollama isn't reachable or `MODEL_ENABLED=false`; files stay UNRESOLVED (safe). |
| `modelSkippedBudget` > 0 | The budget was reached; the next run continues with deferred files. |
| Vector retrieval disabled at startup | MongoDB is not Atlas / Atlas Local, or it's down. Lexical retrieval still works. |
| Old AI answers after a prompt change | Bump `ModelExtractor.PROMPT_VERSION` (or `EvidenceValidator.VERSION`); the cache key changes. |
| Many AI calls on irrelevant files | Re-calibrate `VECTOR_MIN_SCORE` for your embedding model (see docs). |
| First call ~30 s | Model cold start; `keep-alive` keeps it warm afterwards. |

## From prototype to production
- **Runs**: asynchronous jobs partitioned by file-id range across workers, with progress and resume.
- **Freshness**: Kafka change events trigger incremental fact sync and cache invalidation.
- **Documents**: OCR and Hebrew handling at ingestion; a Hebrew-capable model (e.g. DictaLM / Qwen) and multilingual embeddings (bge-m3), re-calibrated.
- **Model serving**: vLLM via Spring AI's OpenAI-compatible starter; only configuration changes.
- **Security**: closed network, RBAC on checks and decisions, a full audit trail (every result is reproducible from check version + facts + extractor versions), document text treated as data.
