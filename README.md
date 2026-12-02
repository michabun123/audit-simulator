# Audit Checks Simulator

> **Data First, Rules First, AI only when it's absolutely necessary.**

| | |
|---|---|
| 📄 Submission (answer + Java appendix) | https://audit-simulator-submission-876762733422.s3.amazonaws.com/index.html |
| ▶️ Live demo (fictional data, no login) | http://audit-simulator.18-209-198-252.sslip.io |
| 💻 Source code | https://github.com/michabun123/audit-simulator |

A working prototype for the home assignment *"recurring checks over millions of files"*. All files, names, companies
and amounts are **fictional**.

The audit team defines checks as **data** (no code, no deploy) and runs them over all files. Answers come from the
cheapest source that can prove them:
1. **Data first.** Structured screen fields decide about 98% of conditions.
2. **Rules first.** Deterministic text rules read documents only for files where the outcome depends on it.
3. **AI only when absolutely necessary.** A local model (Spring AI → Ollama) is called only if a deterministic
   *necessity gate* proves it can change the outcome. It runs with the smallest possible request and its answer
   is validated.

Anything that cannot be proven is reported as **UNRESOLVED** with exactly what is missing. The system never guesses.

## Measured (laptop, qwen2.5:3b + nomic-embed-text, local)

| | |
|---|---|
| Files | 100,007 (assignment files A–G + 100k synthetic) |
| Conditions decided from structured data | **170,033** |
| Files that needed text rules | 7,524 (7.5%) |
| **AI calls avoided by the necessity gate** | **1,212** |
| AI calls made / productive | 22 / **22** (0 wasted) |
| **Tokens per AI call** | **~248** |
| Chunks embedded in MongoDB | 41, out of 222k documents |
| Threshold-only change | **0 AI calls**, only the "delta band" is re-extracted by rules |
| Repeat run | 0 AI calls, ~15 ms for the assignment files |

## Repository

```
audit_simulator/
├── backend/     Spring Boot 3.5 · Spring AI 1.1 · PostgreSQL (system of record) · MongoDB Atlas ($vectorSearch)
├── frontend/    React 18 + TypeScript + Vite · nginx in production
├── docs/        SPRING_AI_OPTIMIZATION.md — setup + minimal-token call examples (copy-ready)
├── k8s/         namespace/config · postgres · mongo · ollama · backend · frontend
└── docker-compose.yml
```

| Part | README |
|---|---|
| Backend: architecture, API, schema, configuration, tests | [backend/README.md](backend/README.md) |
| Frontend: structure, scripts, Docker/nginx | [frontend/README.md](frontend/README.md) |
| Spring AI: setup and optimized calls | [docs/SPRING_AI_OPTIMIZATION.md](docs/SPRING_AI_OPTIMIZATION.md) |
| Hands-on Q&A (questions by Michael Bunger, answers mapped to code lines) | [docs/HANDS_ON_QA.md](docs/HANDS_ON_QA.md) |
| AWS demo deployment (one EC2, docker compose, owner-IP only) | [deploy/aws/README.md](deploy/aws/README.md) |

## Architecture

```
                 ┌──────────────────────── frontend (React, nginx :8099) ────────────────────────┐
                 │  checks & versions · run · Data/Rules/AI funnel · evidence + quote · auditor  │
                 └───────────────────────────────┬────────────────────────────────────────────────┘
                                                 │ /api (same origin)
┌────────────────────────────────────────── backend (Spring Boot :8098) ──────────────────────────────────────────┐
│ Check Registry (JSON DSL, immutable versions, diff)                                                             │
│ Rule Engine: pages of files · set-based fact load · TRUE/FALSE/UNKNOWN · short-circuit · cheapest tier first    │
│   ├─ 1 DATA   Fact Store (PostgreSQL): structured facts with provenance                                         │
│   ├─ 2 RULES  text rules (deterministic) → facts with quote + document                                          │
│   └─ 3 AI     necessity gate → [MongoDB $vectorSearch, file-scoped, lazy embeddings] → Spring AI ChatClient      │
│               → EvidenceValidator (verbatim quote, dates written, conservative bounds) → fact (needs review)    │
│ Attempt cache: (file, fact, extractor version, document-set hash) — including "not found" / "not necessary"     │
└─────────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
        PostgreSQL :5434 (files, fields, documents, facts, checks, runs)   MongoDB Atlas Local :27020 (chunks + vectors)
        Ollama :11434 (qwen2.5:3b, nomic-embed-text) — inside the closed network
```

## Run everything

Prerequisites: Docker, and Ollama on the host with `qwen2.5:3b` and `nomic-embed-text` pulled. Without Ollama, set
`MODEL_ENABLED=false`: rules still work and AI-only cases stay UNRESOLVED.

```powershell
docker compose up -d --build
```
Then open **http://localhost:8099**, select `v1`, and click **Run over all files**. Click a file to see its evidence.

To develop locally:
```powershell
docker compose up -d postgres mongo
```
```powershell
mvn -f backend/pom.xml spring-boot:run
```
```powershell
npm --prefix frontend install
```
```powershell
npm --prefix frontend run dev
```
The UI runs on http://localhost:5176 and proxies `/api` to http://localhost:8098.

## Results on the assignment's files

| File | Outcome | How it was decided |
|---|---|---|
| **A** | MATCH | 2 structured fields (Data). **No AI.** |
| **B** | **UNRESOLVED** | Turnover from data. The interested-party statement is found by text rules but has **no date**. The gate proves AI cannot add a grounded date, so it is **not called**. Open question: the status on 31.12.2025. |
| **C** | NO_MATCH | 8M ≤ 10M from data. Its 5 documents are **never read**. |
| D *(extra)* | MATCH, needs review | The date is written in prose, so the gate allows AI (1 call). The dates are validated against the quote. |
| E *(extra)* | UNRESOLVED | Turnover exists but is not verified, so it is not proof. |
| F *(extra)* | NO_MATCH | Authoritative registry: "none". |
| G *(extra)* | MATCH, needs review | A paraphrase with no keyword. Found only by MongoDB vector search, then 1 AI call. "Since 2019" becomes the conservative 2019-12-31. |

Lowering the threshold to 7M re-extracts **only C** (rules, 0 AI). Raising it re-extracts nothing. Shadow verification
recomputes a sample without the cache and expects 0 mismatches.

## Tests

```powershell
mvn -f backend/pom.xml test
```
```powershell
npm --prefix frontend test
```
- Backend: **43 tests**, including a Testcontainers replay of the assignment on **real PostgreSQL + MongoDB Atlas Local**.
- Frontend: 5 tests.

## Troubleshooting

| Symptom | Fix |
|---|---|
| UI shows "Backend not reachable" | Start the backend (8098); in dev, Vite proxies `/api` there. |
| Every AI case stays UNRESOLVED | Ollama isn't reachable at `OLLAMA_BASE_URL`, or the models aren't pulled. |
| `$vectorSearch` errors | You're on plain `mongod`. Use `mongodb/mongodb-atlas-local` or Atlas. |
| Ports already in use | This project uses 5434 / 27020 / 8098 / 8099 / 5176 because other local projects use the defaults. |
