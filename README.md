# Audit Checks Simulator

A working prototype for the home assignment *"recurring checks over millions of files"*.
All files, names, companies and amounts are **fictional**.

> **Core idea: facts are extracted once, rules are evaluated many times.**
> Reading documents, and running an AI model even more so, is expensive and slow. Using a fact that is already
> extracted is almost free.
>
> Checks are **declarative** (data, not code) and are evaluated with **three-valued logic (TRUE / FALSE / UNKNOWN)**
> over a **Fact Store** in which every fact carries its **provenance**: where it came from, how it was obtained, and
> from which inputs. Structured data is always used first. A **local model** is only a targeted *evidence
> extractor*. It is called only when a condition is still UNKNOWN **and** the outcome depends on it, and it never
> decides. Anything that cannot be proven goes to an auditor as **UNRESOLVED**, together with exactly what is missing.

---

## Contents
1. [Results on the assignment's files](#results-on-the-assignments-files)
2. [Architecture](#architecture)
3. [How a check is defined and run](#how-a-check-is-defined-and-run)
4. [Evidence escalation and the local model](#evidence-escalation-and-the-local-model)
5. [Cost, performance and change (measured)](#cost-performance-and-change-measured)
6. [Tech stack](#tech-stack)
7. [Project structure](#project-structure)
8. [API reference](#api-reference)
9. [Database schema](#database-schema)
10. [Environment variables](#environment-variables)
11. [Running locally](#running-locally)
12. [Docker](#docker)
13. [Kubernetes](#kubernetes)
14. [Tests](#tests)
15. [Troubleshooting](#troubleshooting)
16. [From prototype to production](#from-prototype-to-production)

---

## Results on the assignment's files

Check: *turnover 2025 > 10M ₪ **AND** interested party in another company on 31.12.2025*.

| File | c1 turnover > 10M | c2 interested party on 31.12.2025 | Outcome | Evidence | Model used? |
|---|---|---|---|---|---|
| **A** | TRUE: 12M, structured, verified | TRUE: structured record, valid from 2019-04-01 | **MATCH** | 2 screen fields | **No** |
| **B** | TRUE: 12M, structured, verified | **UNKNOWN**: "was an interested party in Galil Trading Ltd.", **no date** | **UNRESOLVED** (needs review) | quote from the accountant letter (document + highlighted sentence) | **Yes, only here**: it looked for a date and found none. A date taken from the letter header is **rejected** |
| **C** | **FALSE**: 8M ≤ 10M | **SKIPPED**: not needed | **NO_MATCH** | screen field | **No**: its 5 documents are never read |
| D *(extra)* | TRUE: 15M | TRUE: "signed on 3 March 2024 … through the end of 2025" | MATCH (needs review) | model-extracted dates, validated against the quote | Yes: the dates are written in prose |
| E *(extra)* | **UNKNOWN**: 11M but **not verified** | TRUE | UNRESOLVED | screen fields | No |
| F *(extra)* | TRUE: 20M | **FALSE**: registry says "none" (authoritative) | NO_MATCH | screen field | No |

**What is established and what stays open**
- **B**: turnover is above the threshold, and a text says the owner *was* an interested party.
  Open: **whether that status held on 31.12.2025**. The system does not infer it; the auditor decides, and that decision is stored as a verified fact.
- **C**: the check does not apply. The interested-party status is **unknown but irrelevant** to this check. It is recorded as *skipped*, never as FALSE, which matters when the threshold changes (see below).

## Architecture

```
 File screens (structured fields) ─┐       field_mapping (data)
                                   ├─► ① Fact Store  facts + provenance (source, method, verified, quote, basis hash)
 Documents (text) ─────────────────┘        ▲   ▲
                                            │   └── extraction_attempt cache (incl. "searched, found nothing")
 ② Check Registry (declarative JSON, immutable versions, diff between versions)
                                            │
 ③ Rule Engine: pages of files, set-based fact load, 3-valued logic, short-circuit
          │ condition UNKNOWN and the outcome depends on it?
          ▼
 ④ Escalation, cheapest tier first:  text rules (deterministic)  →  local model (RAG within ONE file)
                                                                    → EvidenceValidator (quote verbatim, dates written)
          ▼
 ⑤ Results + Auditor UI: outcome, per-condition evidence and source, "needs review", auditor decisions → verified facts
```

| Decision | Why | Trade-off |
|---|---|---|
| Fact Store between data and rules | A threshold change is a pure re-evaluation; extraction work is never repeated | One more layer to keep fresh (handled by basis hashes) |
| Three-valued logic | "Evidence not sufficient" is a first-class result, so the system never guesses | Auditors get a review queue |
| Short-circuit + cheapest-first escalation | Only the work that can change an outcome is done (file C reads nothing) | Facts for skipped conditions are created later, on demand |
| Model extracts, rules decide | Small local model, deterministic validator, explainable outcome | Paraphrased evidence may be rejected (the safe failure) |
| Attempt cache keyed by (file, fact, extractor **version**, document-set hash) | Nothing is paid twice; new documents or a new prompt invalidate exactly what they should | Needs versioning discipline (bump the version on any prompt change) |
| PostgreSQL + JdbcClient, set-based SQL | Facts are relational; structured sync is one SQL statement for any number of files | No ORM conveniences (not needed here) |

## How a check is defined and run

A check is JSON. In the UI the auditor edits parameters; no code is written and nothing is deployed.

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

- **Saving** compiles the check first: unknown parameters, an operator that doesn't fit the fact type, or duplicate ids are rejected with a list of errors. Saving under an existing key creates the **next immutable version**, and the response contains the **diff** (`factsReusable: true` when only parameters changed).
- **Running** evaluates every file in pages of 500: one query for the page's facts, one for its document hashes, in-memory evaluation, and one batch insert of results.
- **The auditor sees**, per file: the outcome, "needs review" (the outcome rests on unverified evidence), and per condition the status, an explanation, the value, the method (STRUCTURED / TEXT_RULE / MODEL / AUDITOR), whether it is verified, the source (screen/field or document), and the **quote highlighted inside the document**. For UNRESOLVED files the auditor records a decision. It becomes a verified AUDITOR fact that every later run of every check reuses.

## Evidence escalation and the local model

| Tier | What | Cost | When |
|---|---|---|---|
| 0 | Structured facts (screens, synced through `field_mapping`) | free | always |
| 1 | **Text rules**: "interested party / shareholder / holds N% / director of" + company + dates with since / from / until / as of | ~free, deterministic | condition UNKNOWN **and** it matters |
| 2 | **Local model**: retrieve the top-3 passages of **this file only**, ask for JSON `{quote, company, validFrom, validTo, passage, found}` | ~600 tokens, seconds | still UNKNOWN after tier 1 **and** it matters **and** budget is left |

**The validator** is deterministic and costs zero extra calls. It rejects or downgrades model output:
- the quote must appear **verbatim** in a passage that was actually sent;
- the company must appear in that passage;
- **every date must be written in the quoted sentence.** For file B, a date taken from the letter header ("Date: 14.05.2024") is dropped, so B correctly stays UNRESOLVED. The integration test proves this with a stub model that deliberately returns that date.

Lessons from running it against qwen2.5:3b (recorded in the code):
- **Field order matters.** Asking for `found` first produced a wrong `found=false` for D. Asking for the quote first and the verdict last fixed it.
- **The model copies whatever surrounds the passage.** A "(Accountant letter)" label in the prompt ended up inside the quote, and the validator rejected it. Labels were removed, which also saves tokens.
- Each prompt change bumps `PROMPT_VERSION`, so cached answers from the old prompt are not reused.

## Cost, performance and change (measured)

**Assignment files (6 files, qwen2.5:3b on CPU)**

| Run | Change | Extraction work | Time |
|---|---|---|---|
| v1, threshold 10M | first run | 2 text-rule runs, **2 model calls (B, D), ~600 tokens** | ~12 s (model) |
| v1 again | nothing | **0** (cache) | 15 ms |
| v2, threshold **7M** | only the threshold | **only file C** (1 text-rule run, 0 model calls); C becomes MATCH (needs review) | 24 ms |
| v3, threshold **15M** | only the threshold | **none** | 6 ms |
| v1 + shadow verify (6 files) | recompute without the cache | — | **0/6 mismatches** |

**Scale: 100,006 files** (synthetic generator, `POST /api/demo/synthetic?count=100000`)

| Metric | v1 (10M) | v2 (7M, threshold only) |
|---|---|---|
| Conditions decided from structured facts | 169,995 | 169,995 |
| Conditions skipped (not needed) | 19,188 | 16,145 |
| Text-rule extractions | 7,559 (7.6% of files) | **3,043** (only the new band) + 3,057 cache hits |
| Files needing the model | ~3,054 (**3.1%**): 10 within budget, 3,044 deferred | 10 within budget, 13 cache hits |
| Run time (single thread, laptop) | 83 s | 81 s |

**Extrapolating to the assignment (20 checks × 1M files)**
- Rule evaluation: ~20M (file, check) pairs, set-based, minutes per check, no model.
- Model calls: ~3% of files per check need text. After deduplication across checks that share a fact type (one interested-party fact serves every check), that is **≈150k model calls ≈ 100M tokens** for the first full cycle. On one GPU this is a few hours.
- Later cycles touch only files whose documents or fields changed.
- **A threshold-only change costs 0 model calls**, except for files that newly enter the "delta band" (when lowering) and whose skipped condition is extracted for the first time.
- Compared with "LLM on every file for every check" (20M calls, ~10k+ tokens each), this is **two to three orders of magnitude** less work.

**What to verify before relying on the saving**
1. The **diff** says `factsReusable: true` (same facts, period, operator, verification rule, as-of date).
2. **Freshness**: text and model facts are bound to the file's document-set hash. A new or changed document makes them stale, and the cache misses.
3. **"Skipped" is not FALSE.** Lowering the threshold makes the engine extract C's evidence instead of reusing a non-existent answer.
4. **Shadow verification** (`verifySample`): recompute a random sample without the cache and require 0 mismatches.
5. Monitoring: UNKNOWN rate, validator rejection rate, model-budget deferrals, and auditor overrides.

## Tech stack
| Layer | Choice |
|---|---|
| Runtime | Java 21, Spring Boot 3.5.16 (web, validation, JDBC, actuator), virtual threads |
| Storage | PostgreSQL 16, Flyway, `JdbcClient`, JSONB for check definitions and results |
| Local model | Ollama (`qwen2.5:3b`) over plain `RestClient`, JSON-schema structured output, temperature 0 |
| UI | Single static page (vanilla JS) served by Spring Boot |
| Tests | JUnit 5, AssertJ, Mockito, `@WebMvcTest`, **Testcontainers PostgreSQL** |
| Ops | Docker (multi-stage, non-root), docker-compose, Kubernetes manifests |

## Project structure
```
audit_simulator/
├── pom.xml · Dockerfile · docker-compose.yml · k8s/
└── src/main/java/com/mnjlabs/auditsim/
    ├── check/        CheckDefinition (DSL) · CheckCompiler (validate + resolve) · CompiledCheck · CheckDiff
    ├── domain/       Fact (with provenance) · FactType · Method · Truth · Outcome · SourceDocument
    ├── engine/       Logic3 (Kleene) · ConditionEvaluator · FileEvaluator (short-circuit, escalation) · RunContext/RunStats
    ├── extraction/   TextRuleExtractor · PassageRetriever · ModelExtractor · OllamaModelClient · EvidenceValidator
    │                 · ExtractionService (attempt cache) · FactFreshness · DateGrounding · Hashing
    ├── repository/   Fact · File · Attempt · Check · Run repositories (JdbcClient, batch inserts)
    ├── service/      CheckService (versions) · RunService (paging, shadow verify) · FileService (auditor facts)
    ├── web/          REST controllers · DTOs · GlobalExceptionHandler (ProblemDetail)
    └── demo/         DemoSeeder (files A–F + check v1) · SyntheticDataGenerator
    resources/        application.yml · db/migration/V1__init.sql · static/index.html (auditor UI)
```

## API reference
Base URL `http://localhost:8098`. Errors are RFC 7807 `ProblemDetail`.

### `GET /api/checks`
All versions, newest first per key.

### `POST /api/checks`
Saves a check as v1, or as the next version of an existing key.
```json
{ "checkKey": "TURNOVER_AND_INTERESTED_PARTY", "createdBy": "auditor-1", "definition": { "…": "see above" } }
```
Response `201`:
```json
{ "id": 2, "checkKey": "TURNOVER_AND_INTERESTED_PARTY", "version": 2, "definition": { "…": "…" },
  "diffFromPrevious": { "changes": ["param turnoverThreshold: 10000000 → 7000000"], "factsReusable": true,
                        "notes": ["facts reusable: re-evaluation is a pure rule recomputation; …"] } }
```
`400` with `"errors": ["c1: unknown parameter 'x'", …]` when the check does not compile.

### `POST /api/checks/{id}/runs`
```json
{ "maxModelCalls": 20, "verifySample": 6 }
```
Response:
```json
{ "id": 3, "checkKey": "TURNOVER_AND_INTERESTED_PARTY", "checkVersion": 2, "status": "COMPLETED",
  "stats": { "files": 6, "outcomes": { "MATCH": 3, "NO_MATCH": 1, "UNRESOLVED": 2 },
             "conditionsDecidedFromStore": 8, "conditionsSkipped": 0, "textRuleRuns": 1, "textRuleCacheHits": 1,
             "modelCalls": 0, "modelCacheHits": 1, "modelSkippedBudget": 0, "modelRejected": 0,
             "promptTokens": 0, "completionTokens": 0, "needsReview": 4,
             "shadowCompared": 6, "shadowMismatches": 0, "durationMs": 24 } }
```

### `GET /api/runs?limit=20` · `GET /api/runs/{id}`

### `GET /api/runs/{id}/results?outcome=UNRESOLVED&needsReview=true&offset=0&limit=50`
```json
{ "total": 2, "offset": 0, "limit": 50, "items": [ {
  "fileId": "B", "outcome": "UNRESOLVED", "needsReview": true,
  "conditions": [
    { "id": "c1", "status": "TRUE", "explanation": "12,000,000 ₪ > 10,000,000 ₪", "method": "STRUCTURED", "verified": true,
      "sourceRef": "FINANCIALS/VERIFIED_TURNOVER#3" },
    { "id": "c2", "status": "UNKNOWN", "explanation": "mentioned without a date — cannot establish status on 2025-12-31",
      "method": "TEXT_RULE", "verified": false, "value": "Galil Trading Ltd.", "sourceRef": "document:2", "documentId": 2,
      "quote": "In previous years the file owner was an interested party in Galil Trading Ltd." } ] } ] }
```

### `GET /api/runs/{id}/results/{fileId}`
One file's result.

### `GET /api/files?limit=50` · `GET /api/files/{id}`
`GET /api/files/{id}` returns the file's screen fields, documents, and all facts with provenance.

### `GET /api/documents/{id}`
Document text (the UI highlights the quote).

### `POST /api/files/{id}/auditor-facts`
```json
{ "factType": "INTERESTED_PARTY", "valueText": "Galil Trading Ltd.", "validFrom": "2021-01-01", "validTo": null,
  "negated": false, "auditor": "auditor-1", "note": "confirmed against registry extract" }
```
`201` with the stored fact (method `AUDITOR`, verified). The next run turns B into MATCH.

### `POST /api/demo/synthetic?count=100000`
Adds deterministic synthetic files for scale runs.

### `GET /actuator/health`
Probes are at `/liveness` and `/readiness`.

## Database schema
| Table | Purpose |
|---|---|
| `tax_file` | files |
| `structured_field` | screen fields: value, period, validity, `negated` (authoritative "none"), `verified` |
| `document` | document text + `content_hash` |
| `field_mapping` | which screen/field feeds which fact type (data, not code) |
| `fact` | **Fact Store**: value / validity / negated, `method`, `verified`, `confidence`, `source_ref`, `document_id`, `quote`, `extractor_version`, `basis_hash` |
| `extraction_attempt` | cache of extraction **work**: PK (file, fact type, extractor, version, document-set hash), outcome FOUND / NOT_FOUND / REJECTED, tokens |
| `check_definition` | `(check_key, version)` unique; definition JSONB |
| `check_run` | status, timing, stats JSONB |
| `check_result` | `(run_id, file_id)`; outcome, `needs_review`, per-condition evidence JSONB |

Full DDL: [`V1__init.sql`](src/main/resources/db/migration/V1__init.sql).

## Environment variables
| Variable | Default | Controls |
|---|---|---|
| `SERVER_PORT` | `8098` | HTTP port |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `jdbc:postgresql://localhost:5434/auditsim` / `auditsim` / `auditsim` | database |
| `MODEL_ENABLED` | `true` | `false` = rules and text only |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | local model server |
| `MODEL_NAME` | `qwen2.5:3b` | model (part of the cache key) |
| `DEFAULT_MAX_MODEL_CALLS` | `50` | per-run model budget; overflow stays UNKNOWN and is picked up later |
| `SEED_DEMO` | `true` | seed files A–F and check v1 into an empty database |

## Running locally
Prerequisites: Java 21+, Maven 3.9, Docker. Ollama with `qwen2.5:3b` is optional; without it, set `MODEL_ENABLED=false`.

```powershell
docker compose up -d postgres
```
```powershell
mvn spring-boot:run
```
Open **http://localhost:8098**, select `v1`, and click **Run over all files**. Click a file to see its evidence.
To try a threshold change, enter `7000000` and click **Save as new version**, then run it.

## Docker
```powershell
docker compose up -d --build
```
This starts PostgreSQL (host port 5434) and the app (8098). The app uses the host's Ollama via `host.docker.internal`; `--profile ollama` starts a dedicated one. The image is multi-stage and runs as non-root user 10001.

## Kubernetes
```powershell
kubectl apply -f k8s/
```
The manifests contain the namespace + ConfigMap + Secret, a PostgreSQL StatefulSet, an in-cluster Ollama (closed network: pre-load the model from an internal mirror), and the app with startup/readiness/liveness probes.

## Tests
```powershell
mvn test
```
There are **33 tests**:
- **Three-valued logic** and every condition rule: strict threshold, unverified value, authoritative vs non-authoritative intervals, registry "none".
- **File evaluation**: file C reads nothing; B goes text → model → UNRESOLVED; when a text rule decides, the model is never called.
- **Text rules**: since / from-to / as of / no-longer, negation.
- **Validator**: B's header date is dropped, non-verbatim quotes and foreign companies are rejected, D's prose dates are grounded.
- **Compiler and diff**.
- **Web validation**.
- **`AssignmentScenarioIntegrationTest`** (Testcontainers PostgreSQL) replays the whole assignment:
  - A–F outcomes;
  - exactly 2 model calls;
  - the rerun costs 0 calls;
  - the 7M threshold re-extracts only C;
  - shadow verification shows 0 mismatches.

## Troubleshooting
| Symptom | Cause / fix |
|---|---|
| `Connection refused` on 5434 | `docker compose up -d postgres`. Port 5434 is used because 5432/5433 are taken by other local projects. |
| Every text-only file stays UNRESOLVED, `modelSkippedDisabled` > 0 | Ollama is not reachable at `OLLAMA_BASE_URL`, or `MODEL_ENABLED=false`. This is the safe fallback. |
| `modelSkippedBudget` > 0 | The per-run budget was reached. Those files stay UNKNOWN and the next run continues with them. |
| First model call takes ~30 s | Ollama is loading the model into memory. |
| A changed prompt still returns old answers | Bump `ModelExtractor.PROMPT_VERSION`. The cache is keyed by extractor version. |
| Tests fail to start a container | Docker must be running (Testcontainers). |

## From prototype to production
- **Runs**: asynchronous jobs partitioned by file-id ranges across workers, with progress and resume. Today a run is synchronous and single-threaded (100k files in ~80 s).
- **Freshness**: Kafka change events (screen updated, document added) trigger incremental re-sync and invalidation instead of hash checks at read time.
- **Documents**: OCR and Hebrew handling at ingestion; a multilingual model with Hebrew support (e.g. Qwen / DictaLM) on a GPU node; hybrid BM25 + multilingual embeddings, but only for escalated files.
- **Fact-type catalogue**: new fact types plug in as mapping rows plus an extractor; checks combine them without code.
- **Security**: closed network, RBAC on checks and auditor decisions, a full audit trail (every result is reproducible from check version + facts + extractor versions), and document text treated as data, never as instructions.
