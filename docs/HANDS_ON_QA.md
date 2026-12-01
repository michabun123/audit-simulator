# RAG hands-on: questions and answers

> **Our position: Data First, Rules First, AI only when it's absolutely necessary.
> Rule number one: save the organization money.**

Every question below was asked by **Michael Bunger** while preparing the interview assignment and building this
prototype. Answers are short and plain, and each one points to the exact Spring Boot code. Each step ends with a
review box; tick it once you have read the answer and checked the code yourself.

---

## Q1. What exactly does the interviewer ask for?

**The situation**
- A tax authority holds **millions of files**. Each has structured fields (screens) and documents (text).
- An audit team wants to **run recurring checks over all files**, and **change checks without building a new system each time**.
- The network is **closed**: no internet, so any model must be local.

**The example check**
"Turnover 2025 > 10M ₪ **and** the owner is an interested party in another company **on 31.12.2025**."
Evidence may be a field or text, and **may not be enough to decide**.

| File | What is known |
|---|---|
| A | turnover 12M (verified) + a structured record valid on 31.12.2025 |
| B | turnover 12M + text says the owner *was* an interested party, **no clear date** |
| C | turnover **8M** + many documents, links never verified |

**What to hand in**: one DOCX, at most 2 pages, about 2.5 hours of work, no code required.
1. **One end-to-end flow.** How the team defines and runs a check, how data and documents are processed, and what the auditor sees. For A–C: the result, which evidence, and **at which stage, if at all, RAG or a model is used**. If evidence is missing, say what is known and what stays open. **A model is not mandatory.**
2. **Cost, performance, change**, for 20 checks × 1M files:
   - the processing volume and the number of local-model calls, with the assumptions behind them;
   - what can be saved when **only the turnover threshold** changes;
   - what to verify before trusting that saving.
3. **The decision you made**, and how you verified it on one file.

**What they are really testing**
- Do you throw AI at everything, or use judgement?
- Do you think about cost?
- Do you handle "not enough evidence" honestly?
- Can checks change cheaply?

**The four traps**
- "A model is not mandatory": a hint that the best answer uses AI rarely.
- B has no date: the right answer is *UNRESOLVED*, not a guess.
- C's documents are irrelevant: don't read them.
- A threshold change: don't recompute what didn't change.

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q2. Our position, in one sentence?

**Data First, Rules First, AI only when it's absolutely necessary, and always save the organization money.**

| Tier | Source | Cost | In code |
|---|---|---|---|
| 1. Data | structured fields → facts | ≈ 0 (SQL) | [FileEvaluator.java:41](../backend/src/main/java/com/mnjlabs/auditsim/engine/FileEvaluator.java#L41) |
| 2. Rules | deterministic text rules | ≈ 0 (CPU) | [FileEvaluator.java:49](../backend/src/main/java/com/mnjlabs/auditsim/engine/FileEvaluator.java#L49) |
| 3. AI | local model, only after the necessity gate | ~250 tokens per call | [ModelExtractor.java:125](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L125) |

The order is never reversed. A file stops at the first tier that decides it.
Measured on 100,007 files: about 95% of conditions were decided without reading any text, and AI was needed for
about 2.4% of files.

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q3. When the answer isn't there, or similarity is low, do we still call the AI?

**No.** If we don't know, we say so, without AI. There are three exits that cost no tokens:

| Situation | Answer | Who decides | Code |
|---|---|---|---|
| Data already decides (A, C) | MATCH / NO_MATCH | the rule engine | [FileEvaluator.java:41](../backend/src/main/java/com/mnjlabs/auditsim/engine/FileEvaluator.java#L41) |
| The statement is known but **no passage has any date** (B) | **UNRESOLVED: "status on 31.12.2025 not established, more data needed"** | gate 1 | [ModelExtractor.java:125-135](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L125) |
| Nothing explicit, and **vector similarity < 0.85** | **"not found"** → UNRESOLVED | gate 2 + MongoDB vector search | [ModelExtractor.java:144-148](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L144), [PassageRetriever.java:94](../backend/src/main/java/com/mnjlabs/auditsim/extraction/PassageRetriever.java#L94) |

- The **vector database alone** is enough to say "there is no relevant evidence in this file". That's a single local query, with no AI.
- **Careful: high similarity ≠ an answer.** B's sentence is very similar to the question, but it has no date. That is why gate 1 checks *what the model could add*, not only similarity.
- The 0.85 bar is **measured, not guessed**: real evidence scored 0.867–0.910, filler 0.761–0.836 ([application.yml:55-58](../backend/src/main/resources/application.yml#L55)). At 0.75, 11 of 42 AI calls were wasted; at 0.85, none were.

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q4. What exactly are the request and the response? And what happens when a document changes?

**Request = Retrieve + Augment.** Response = Generate, and then **Validate**.

1. **Retrieve**: only **this file's** chunks; lexical search plus MongoDB `$vectorSearch` filtered by `fileId` ([VectorIndex.java:153-164](../backend/src/main/java/com/mnjlabs/auditsim/vector/VectorIndex.java#L153)).
2. **Augment**: the top 3 chunks, at most 900 characters, numbered `[1] … [2] …`, no labels. The question sits in the static system prompt ([ModelExtractor.java:69](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L69), [ModelExtractor.java:162-168](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L162)).
3. **Generate**: one Spring AI call returning JSON `{quote, company, validFrom, validTo}` ([SpringAiModelClient.java:42-57](../backend/src/main/java/com/mnjlabs/auditsim/extraction/SpringAiModelClient.java#L42)).
4. **Validate**: the quote must be verbatim in the file, and the dates must be written in the quote; otherwise the answer is rejected ([EvidenceValidator.java:37-48](../backend/src/main/java/com/mnjlabs/auditsim/extraction/EvidenceValidator.java#L37)).

**The model never decides the check. It only extracts evidence, and the rules decide.**

**What a change invalidates.** Each kind of change touches only its own work:

| What changed | What happens | Code |
|---|---|---|
| A **document** | Only that document is re-chunked and re-embedded (content hash). Facts from the old version are retired. The model is unchanged and treats every document the same way. | [VectorIndex.java:118](../backend/src/main/java/com/mnjlabs/auditsim/vector/VectorIndex.java#L118), [FactFreshness.java:29-31](../backend/src/main/java/com/mnjlabs/auditsim/extraction/FactFreshness.java#L29) |
| **Retrieval settings** (threshold, passages, budget) | The gate tag changes, so only the affected decisions re-run | [ModelExtractor.java:97](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L97) |
| The **prompt or validator** | The version changes, so old answers are never reused | [ModelExtractor.java:52](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L52) |
| A **check threshold** | Rules are recomputed; **0 AI calls, 0 embeddings** | [ExtractionService.java:66](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ExtractionService.java#L66) |

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q5. Best optimizations and the most "honest" answers: where are they in the code?

| Setting | Value | Why | Where |
|---|---|---|---|
| Temperature | **0** | Deterministic: the same input gives the same answer, so it can be cached. | [application.yml:34](../backend/src/main/resources/application.yml#L34), [SpringAiModelClient.java:51](../backend/src/main/java/com/mnjlabs/auditsim/extraction/SpringAiModelClient.java#L51) |
| Chunk size | **320 characters** (sentence windows, ~80 tokens) | Our evidence is one sentence: precise retrieval and short prompts. | [application.yml:53](../backend/src/main/resources/application.yml#L53), [Chunker.java:44](../backend/src/main/java/com/mnjlabs/auditsim/vector/Chunker.java#L44) |
| Passages / context | **3 / 900 characters** | Hard cap on input tokens. | [application.yml:45-46](../backend/src/main/resources/application.yml#L45) |
| Output cap | **160 tokens** | The longest real answer is about 100 tokens. | [application.yml:47](../backend/src/main/resources/application.yml#L47), [SpringAiModelClient.java:53](../backend/src/main/java/com/mnjlabs/auditsim/extraction/SpringAiModelClient.java#L53) |
| Static system prompt | question inside, passages outside | The same prefix on every call can be cached. | [SpringAiModelClient.java:42-44](../backend/src/main/java/com/mnjlabs/auditsim/extraction/SpringAiModelClient.java#L42) |
| Structured output | 4 fields, evidence first | Fewer output tokens and more accuracy. | [ModelAnswer.java:11](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelAnswer.java#L11), [ModelExtractor.java:82](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L82) |
| num-ctx / keep-alive | **2048 / 30m** | Less memory; the model stays warm. | [application.yml:35-36](../backend/src/main/resources/application.yml#L35) |
| Lazy embeddings | once per document version | 41 chunks embedded out of 222k documents. | [VectorIndex.java:137](../backend/src/main/java/com/mnjlabs/auditsim/vector/VectorIndex.java#L137) |
| Cached query embedding | once per process | The query never changes. | [VectorIndex.java:153](../backend/src/main/java/com/mnjlabs/auditsim/vector/VectorIndex.java#L153) |
| Budget | max AI calls per run | Cost cap; overflow is **deferred, never guessed**. | [ModelExtractor.java:142](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L142) |

**Two honest corrections**
- **Low temperature ≠ "honest" or "agrees".** It only makes answers repeatable. Honesty comes from:
  - the **gate** (no call when there is nothing to find);
  - the **prompt rule** ("dates only if written");
  - above all, the **validator**, which drops anything not written in the source: [EvidenceValidator.java:77-90](../backend/src/main/java/com/mnjlabs/auditsim/extraction/EvidenceValidator.java#L77).
- **300–500 is the common chunk size, but in tokens, for general documents.** Here the evidence is a single sentence, so smaller chunks measured better. Pick chunk size by measurement, not by habit.

**Prompt lesson (measured):** compress the payload, not the instructions.
- −19% input and −14% output tokens with the same accuracy.
- Shorter wording made the 3B model copy the instructions into its answer.

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q6. When does a file go to A's path, B's path, C's path?

```
Data decides? ── yes: FALSE ──► C  NO_MATCH (documents never read)
      │         └ yes: TRUE + TRUE ──► A  MATCH (no text, no AI)
      no (UNKNOWN and it matters)
      ▼
Text rule finds the statement?
      ├─ yes, with a date ──► decided by rules (no AI)            e.g. C when the threshold is 7M
      ├─ yes, no date, and no passage has ANY date ──► B  UNRESOLVED (no AI)
      ├─ yes, no date, a passage has a date in prose ──► AI once  e.g. D "signed on 3 March 2024"
      └─ no statement ──► vector search (Mongo) ── score < 0.85 ──► UNRESOLVED (no AI)
                                                └─ score ≥ 0.85 ──► AI once  e.g. G "has owned a third of"
```

| File | Path | AI calls |
|---|---|---|
| A | Data | 0 |
| B | Data → Rules → gate 1 says no | **0** |
| C | Data (FALSE, short-circuit) | 0 |
| D *(extra)* | Data → Rules → gate 1 says yes | 1 |
| G *(extra)* | Data → Rules (nothing) → vector → gate 2 says yes | 1 |

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q7. Where does RAG belong in an enterprise, and where does it save money?

**Use RAG where the answer sits in unstructured text and the decision needs a citation**
- audit and compliance, claims, contracts, due diligence / KYC;
- internal knowledge-base Q&A.

**Don't use RAG for**
- **structured questions**: that's SQL;
- **fixed logic**: that's rules;
- **decisions without a human or a validator**.

**Where the money is saved**

| Saving | How | Measured here |
|---|---|---|
| No call where data decides | Data First | ~95% of conditions |
| No call where the model can't help | necessity gate | 1,212 calls avoided per 100k files |
| No call twice | cache keyed by document version and extractor version | repeat run: 0 calls |
| Small calls | 3 short chunks, 4-field JSON, static prompt | ~250 tokens per call |
| No wasted calls | calibrated similarity bar | 22/22 calls productive |
| Small infrastructure | local 3B model, lazy embeddings, `num-ctx` 2048 | runs on a laptop |
| Bounded spend | budget per run, deferral | no runaway cost |

**In numbers for the assignment (20 checks × 1M files)**
- Ours: about **120k AI calls, ≈ 30M tokens** for the first cycle, then only changed files.
- "AI on everything": **20M calls with whole-file context**, several orders of magnitude more.

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q8. The exercise: run it yourself, step by step

| # | Step | Command / action | What you should see |
|---|---|---|---|
| 1 | Start the databases | `docker compose up -d postgres mongo` | both healthy |
| 2 | Start the backend | `mvn -f backend/pom.xml spring-boot:run` | "Vector index chunk_vector_idx is queryable" |
| 3 | Start the UI | `npm --prefix frontend run dev`, then open http://localhost:5176 | the Data / Rules / AI header |
| 4 | Run v1 (10M) | **Run over all files** | A MATCH, B UNRESOLVED, C NO_MATCH; **2 AI calls** (D, G); 1 avoided (B) |
| 5 | Open B | click **B** | the quote, and "mentioned without a date" |
| 6 | Run again | **Run over all files** | **0 AI calls**, milliseconds |
| 7 | Change only the threshold | 7000000 → **Save as new version** → run | diff `factsReusable: true`; only C re-extracted, **0 AI** |
| 8 | Look at the cache | `docker exec -it audit-sim-postgres psql -U auditsim -d auditsim -c "select file_id, extractor, outcome, detail, prompt_tokens, completion_tokens from extraction_attempt"` | B: **NOT_NECESSARY**, 0 tokens |
| 9 | Look at the vectors | `docker exec -it audit-sim-mongo mongosh auditsim --eval "db.doc_chunks.find({}, {embedding: 0})"` | only G's chunks |
| 10 | Run the tests | `mvn -f backend/pom.xml test` | 43 green, including real PostgreSQL + MongoDB |

- [ ] Reviewed by Michael Bunger. Remark: ______________________

---

## Q9. Where in the Spring Boot code are the optimizations? (one list)

| # | Optimization | File : line |
|---|---|---|
| 1 | Data first, then rules, then AI | [FileEvaluator.java:41](../backend/src/main/java/com/mnjlabs/auditsim/engine/FileEvaluator.java#L41), [:49](../backend/src/main/java/com/mnjlabs/auditsim/engine/FileEvaluator.java#L49) |
| 2 | Unknown but irrelevant → skipped (never FALSE) | [FileEvaluator.java:74](../backend/src/main/java/com/mnjlabs/auditsim/engine/FileEvaluator.java#L74) |
| 3 | Gate 1: no date anywhere → no AI | [ModelExtractor.java:125](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L125) |
| 4 | Budget before embedding | [ModelExtractor.java:142](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L142) |
| 5 | Gate 2: low similarity → no AI | [ModelExtractor.java:144](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L144), [PassageRetriever.java:94](../backend/src/main/java/com/mnjlabs/auditsim/extraction/PassageRetriever.java#L94) |
| 6 | Hard context budget, whitespace collapsed | [ModelExtractor.java:162](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L162) |
| 7 | Static system prompt | [ModelExtractor.java:69](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L69) |
| 8 | Schema computed once, evidence first | [ModelExtractor.java:82](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ModelExtractor.java#L82) |
| 9 | Spring AI call: format, temperature 0, numPredict, usage | [SpringAiModelClient.java:42-57](../backend/src/main/java/com/mnjlabs/auditsim/extraction/SpringAiModelClient.java#L42) |
| 10 | Lazy, batched embeddings | [VectorIndex.java:137](../backend/src/main/java/com/mnjlabs/auditsim/vector/VectorIndex.java#L137) |
| 11 | Cached query embedding, file-scoped search, vectors not returned | [VectorIndex.java:153-164](../backend/src/main/java/com/mnjlabs/auditsim/vector/VectorIndex.java#L153) |
| 12 | Validator: verbatim quote, written dates, conservative bounds | [EvidenceValidator.java:37-90](../backend/src/main/java/com/mnjlabs/auditsim/extraction/EvidenceValidator.java#L37) |
| 13 | Never pay twice: attempt cache | [ExtractionService.java:66](../backend/src/main/java/com/mnjlabs/auditsim/extraction/ExtractionService.java#L66) |
| 14 | Freshness: document version + extractor version | [FactFreshness.java:29-31](../backend/src/main/java/com/mnjlabs/auditsim/extraction/FactFreshness.java#L29) |
| 15 | Small-model runtime settings | [application.yml:34-36](../backend/src/main/resources/application.yml#L34) |

Full setup and copy-ready snippets: [SPRING_AI_OPTIMIZATION.md](SPRING_AI_OPTIMIZATION.md).

- [ ] Reviewed by Michael Bunger. Remark: ______________________
