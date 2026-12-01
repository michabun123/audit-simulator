# Spring Boot + Spring AI: minimal-token setup and call examples

> **Data First, Rules First, AI only when it's absolutely necessary.**
> This guide shows *how* the AI part is set up and called with the fewest tokens in the request and the response.
> Every snippet is taken from this repository (`backend/`). All numbers were measured on a laptop with
> `qwen2.5:3b` (chat) and `nomic-embed-text` (embeddings) served by a local Ollama.

---

## 0. Measured results

| | Value |
|---|---|
| Files evaluated | 100,007 (7 assignment files + 100k synthetic) |
| Conditions decided from structured data (no text, no AI) | 170,033 |
| Conditions skipped (outcome already decided) | 19,150 |
| Files that needed text rules | 7,524 (7.5%) |
| **AI calls avoided by the necessity gate** | **1,212** (0 tokens) |
| Files that genuinely needed AI | ~2,434 (2.4%): 20 per run within budget, the rest deferred |
| **Productive AI calls** | **22 / 22** (0 wasted on noise after calibration) |
| **Tokens per AI call** | **~248** (≈ 176 in + 72 out) |
| Chunks embedded in MongoDB | 41 (15 files), out of 222,196 documents |
| Repeat run | 0 AI calls, 0 embeddings |

Prompt A/B on the same model (4 cases):

| Prompt version | Input tokens | Output tokens | Accuracy |
|---|---|---|---|
| v6: 6-field schema, "Passages:" label, separate question line | 884 | 319 | 4/4 |
| v7-terse: cryptic keys `q`/`co`, minimal wording | 468 (−47%) | 218 (−32%) | **2/4**: dates lost, `[1]` copied into quote |
| v8: no numbering, terse rules | 604 (−31%) | 263 (−18%) | **2/4**: instruction text echoed into the quote |
| **v9 (shipped as prompt v7)**: 4-field schema, question in system prompt, passages-only user message | **720 (−19%)** | **274 (−14%)** | **4/4** (+ validator fixes an inverted interval) |

**Lesson:** with small models, *compress the payload, not the instructions*.

---

## 1. Dependencies (`backend/pom.xml`)

```xml
<properties>
    <java.version>21</java.version>
    <spring-ai.version>1.1.8</spring-ai.version>
</properties>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.ai</groupId>
            <artifactId>spring-ai-bom</artifactId>
            <version>${spring-ai.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <!-- ChatClient + EmbeddingModel auto-configured for Ollama -->
    <dependency>
        <groupId>org.springframework.ai</groupId>
        <artifactId>spring-ai-starter-model-ollama</artifactId>
    </dependency>
    <!-- MongoDB Atlas (Local in dev): vector index of document chunks -->
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-mongodb</artifactId>
    </dependency>
</dependencies>
```

Why the plain Ollama starter and not a vector-store starter: the vector search is a hand-written `$vectorSearch` with a
per-file pre-filter and a `$project` that drops the vectors. That gives full control over what is computed and what is
returned.

---

## 2. Configuration (`backend/src/main/resources/application.yml`)

```yaml
spring:
  http:
    client:
      connect-timeout: 5s
      read-timeout: 120s                 # cold model load on CPU can take tens of seconds
  data:
    mongodb:
      uri: ${MONGODB_URI:mongodb://localhost:27020/auditsim?directConnection=true}
  ai:
    ollama:
      base-url: ${OLLAMA_BASE_URL:http://localhost:11434}   # model server inside the closed network
      init:
        pull-model-strategy: never       # no downloads at runtime (closed network)
      chat:
        options:
          model: ${MODEL_NAME:qwen2.5:3b}
          temperature: 0.0               # extraction, not creativity → repeatable, cacheable answers
          num-ctx: 2048                  # prompts are < 600 tokens: small KV cache = less RAM/VRAM
          keep-alive: 30m                # model + static system prefix stay warm between calls
      embedding:
        options:
          model: ${EMBEDDING_MODEL:nomic-embed-text}

audit:
  model:
    max-passages: 3                      # chunks sent to the model
    max-context-chars: 900               # hard budget for passage text (~225 tokens)
    max-output-tokens: 160               # longest real answer ≈ 100 tokens
  vector:
    dimensions: 768
    query-prefix: "search_query: "       # nomic task prefixes (asymmetric retrieval)
    document-prefix: "search_document: "
    chunk-max-chars: 320                 # sentence windows → precise retrieval, short prompts
    num-candidates: 50
    min-score: 0.85                      # calibrated: evidence 0.867–0.910, filler 0.761–0.836
```

Defaults that never change per call (`num-ctx`, `keep-alive`, `temperature`) live in YAML. Per-call options are merged
over them, so the code only sets what it must.

---

## 3. The minimal chat call (`SpringAiModelClient`)

```java
@Component
public class SpringAiModelClient implements LocalModelClient {

    private final ChatClient chat;
    private final String model;
    private final int maxOutputTokens;

    public SpringAiModelClient(ChatClient.Builder builder, AuditProperties props) {
        this.chat = builder.build();                       // auto-configured: base-url, timeouts, YAML defaults
        this.model = props.model().name();
        this.maxOutputTokens = props.model().maxOutputTokens();
    }

    @Override
    public Reply complete(String system, String user, Map<String, Object> jsonSchema) {
        ChatResponse response = chat.prompt()
                .system(system)                            // STATIC → identical prefix every call (prefix/KV cache)
                .user(user)                                // the ONLY varying part: numbered passages
                .options(OllamaChatOptions.builder()
                        .model(model)                      // part of the cache key
                        .format(jsonSchema)                // constrained decoding: always parseable, minimal JSON
                        .temperature(0.0)
                        .numPredict(maxOutputTokens)       // hard cap on output tokens
                        .build())
                .call()
                .chatResponse();                           // keep metadata → exact token usage
        Usage usage = response.getMetadata().getUsage();
        return new Reply(response.getResult().getOutput().getText(),
                usage.getPromptTokens(), usage.getCompletionTokens());
    }
}
```

**Why each line saves tokens or risk**
- `.system(...)` is a constant. On every call the model server sees the same prefix, which it can keep cached while the model is alive.
- `.user(...)` holds only `[1] sentence…\n[2] sentence…`: no labels, no titles, no question (the question is in the system prompt).
- `.format(schema)` uses constrained decoding. Because the model can't emit prose, there are no retries and no "Sure! Here is…" preamble.
- `.numPredict(...)` stops a runaway generation from costing latency.
- `.chatResponse()` instead of `.content()`: the usage metadata goes into the run statistics, so every token is accounted for.

---

## 4. The smallest response: structured output with `BeanOutputConverter`

```java
/** Every key is repeated in every response → every key costs output tokens on every call. */
public record ModelAnswer(String quote, String company, String validFrom, String validTo) {
    public boolean found() { return quote != null && !quote.isBlank(); }   // derived, not generated
}

BeanOutputConverter<ModelAnswer> converter = new BeanOutputConverter<>(ModelAnswer.class);
Map<String, Object> schema = evidenceFirstSchema(converter);              // computed ONCE, reused for every call

ModelAnswer answer = converter.convert(reply.content());                  // JSON → record
```

Re-impose the field order. The order is "evidence first": a small model that writes the quote before anything else
is markedly more accurate.

```java
@SuppressWarnings("unchecked")
static Map<String, Object> evidenceFirstSchema(BeanOutputConverter<ModelAnswer> converter) {
    Map<String, Object> generated = new LinkedHashMap<>(converter.getJsonSchemaMap());
    Map<String, Object> props = (Map<String, Object>) generated.get("properties");
    Map<String, Object> ordered = new LinkedHashMap<>();
    for (RecordComponent rc : ModelAnswer.class.getRecordComponents()) {   // declaration order
        ordered.put(rc.getName(), props.get(rc.getName()));
    }
    generated.put("properties", ordered);
    generated.put("required", List.copyOf(ordered.keySet()));             // always a complete object
    generated.remove("$schema");                                           // metadata the model never needs
    return generated;
}
```

What was removed from the response, and why:
- **`found`**: derived from an empty `quote`.
- **`passage` index**: the validator locates the quote itself.

Together these save about 15 output tokens on every call.

---

## 5. The optimal prompt (static, measured)

```java
static final String SYSTEM = """
        You extract evidence from tax-file documents. Use ONLY the numbered passages.
        Find where the file owner is an interested party: holds or owns shares in a company \
        (e.g. "holds 30% of X Ltd."), is a controlling shareholder, or is a director of it.
        Fill the JSON in order:
        - quote: the single sentence that states such a relationship, copied EXACTLY; "" if none.
        - company: the company named in that quote.
        - validFrom / validTo: the date written inside the quote as yyyy-MM-dd, or yyyy if only a year \
        is written; otherwise "". Never use letter headers or document dates.""";

// The user message: numbered passages only, under a hard character budget.
StringBuilder user = new StringBuilder();
int used = 0;
for (Passage p : passages) {
    String text = p.text().replaceAll("\\s+", " ");                 // whitespace carries no evidence
    if (!sent.isEmpty() && used + text.length() > cfg.maxContextChars()) break;
    user.append('[').append(sent.size() + 1).append("] ").append(text).append('\n');
    used += text.length();
}
```

Rules that came out of the measurements:
1. **Question in the system prompt, passages in the user message.** The varying part of the request is pure evidence.
2. **No labels in front of passages.** The model copied "(Accountant letter)" into its quote, and the verbatim check rejected it.
3. **Explicit dates rule**, "yyyy if only a year". Without it the model padded "since 2019" to `2019-01-01`. The validator turns year-only values into the conservative bound `2019-12-31`.
4. **Don't over-compress instructions.** Cryptic keys and terse rules made the 3B model echo instructions and lose dates.
5. **Version the prompt.** `PROMPT_VERSION` is part of the cache key, so old answers are never reused with a new prompt.

---

## 6. AI only when absolutely necessary: the necessity gate

```java
// Gate 1: the relationship is already known from text rules → the model could only add a DATE.
if (!knownCompanies.isEmpty()) {
    List<Chunk> mentioning = chunks.stream()
            .filter(c -> knownCompanies.stream().anyMatch(co -> c.text().toLowerCase().contains(co)))
            .filter(c -> DateGrounding.hasDateExpression(c.text()))   // any date at all in that passage?
            .limit(cfg.maxPassages())
            .toList();
    if (mentioning.isEmpty()) {
        return Extraction.notNecessary("no passage mentioning the company contains a date");   // file B: 0 tokens
    }
    passages = PassageRetriever.asPassages(mentioning);                // no vector search needed
} else {
    if (!ctx.modelBudgetLeft()) return Extraction.deferred();          // don't embed what won't be sent
    // Gate 2: nothing explicit → semantic discovery (lexical ∪ Mongo $vectorSearch, this file only)
    passages = retriever.hybrid(fileId, docs, chunks, QUERY, QUERY_TERMS, cfg.maxPassages(), ctx.stats());
    if (passages.isEmpty()) {
        return Extraction.notNecessary("no relevant passage");         // filler documents: 0 tokens
    }
}
if (!ctx.modelBudgetLeft()) return Extraction.deferred();              // necessary, but the budget caps cost
```

Before the gate is even reached, two cheaper tiers run:
- **Data First**: structured facts decide about 98% of conditions.
- **Rules First**: deterministic text rules run on the rest.

The model is tier 3 of 3.

---

## 7. Embeddings and MongoDB `$vectorSearch` (lazy, once, file-scoped)

**Create the index**, idempotently, at startup:

```java
Document def = new Document("fields", List.of(
        new Document("type", "vector").append("path", "embedding")
                .append("numDimensions", 768).append("similarity", "cosine"),
        new Document("type", "filter").append("path", "fileId")));        // enables per-file pre-filtering
collection.createSearchIndexes(List.of(
        new SearchIndexModel("chunk_vector_idx", def, SearchIndexType.vectorSearch())));
```

**Embed lazily**, once per document version, in one batch per file:

```java
List<Chunk> missing = docs.stream()
        .filter(d -> !indexed.contains(d.id() + "|" + d.contentHash()))  // unchanged documents are never re-embedded
        .flatMap(d -> chunker.chunk(d).stream())
        .toList();
List<float[]> vectors = embeddingModel.embed(                           // Spring AI EmbeddingModel, ONE call
        missing.stream().map(c -> "search_document: " + c.text()).toList());
```

**Search one file**, without returning vectors:

```java
List<Double> q = queryCache.computeIfAbsent(query,                      // constant query → embedded once per process
        t -> toList(embeddingModel.embed("search_query: " + t)));
List<Document> pipeline = List.of(
        new Document("$vectorSearch", new Document("index", "chunk_vector_idx")
                .append("path", "embedding")
                .append("queryVector", q)
                .append("numCandidates", 50)
                .append("limit", 5)
                .append("filter", new Document("fileId", new Document("$eq", fileId)))),
        new Document("$project", new Document("text", 1).append("docId", 1)
                .append("score", new Document("$meta", "vectorSearchScore"))));  // 768 floats stay in Mongo
```

**Calibrate the bar on your model.** A 0.75 bar let filler documents through: 11 of 42 AI calls were wasted. At 0.85
there were 0 wasted out of 22.

---

## 8. Trust nothing: the deterministic validator (0 extra tokens)

```java
Passage source = findPassage(quote, sent);              // verbatim (whitespace/case-insensitive) in a SENT passage
if (source == null) return reject("quote not found verbatim");
if (!normalize(source.text()).contains(normalize(company))) return reject("company not in source");

switch (DateGrounding.precision(date, quote)) {         // how precisely is the date WRITTEN?
    case EXACT -> use(date);                            // "3 March 2024", "01.02.2023", "end of 2025"
    case MONTH -> use(from ? lastDayOfMonth : firstDayOfMonth);    // conservative bound
    case YEAR  -> use(from ? Dec31 : Jan1);                         // "since 2019" → from 2019-12-31
    case NONE  -> drop("not written in the quoted evidence");      // e.g. a letter-header date
}
if (to != null && to.isBefore(from)) to = null;          // inverted interval = unsupported claim
```

Using an LLM-as-judge on every request would roughly double cost and latency. The deterministic checks catch the
dangerous cases (invented dates, fabricated quotes) for free.

---

## 9. Never pay twice: cache keys and freshness

| What | Key |
|---|---|
| Extraction attempt (incl. "not found", "not necessary") | `(fileId, factType, extractor, version, documentSetHash)` |
| Model extractor version | `model-p{PROMPT_VERSION}-v{VALIDATOR_VERSION}-g{hash(minScore, maxPassages, maxContextChars)}:{model}` |
| Vector chunks | `docId + contentHash` |
| Query embedding | the query string (in-process) |

A derived fact is used only if it came from the current document set **and** the current extractor version
(`FactFreshness`). Changing the prompt, the validator, a gate setting or a document retires exactly the affected
work. Changing a **threshold** retires nothing: it's a pure rule recomputation with 0 AI calls.

---

## 10. Checklist

- [x] Structured data and deterministic rules before any model
- [x] Necessity gate: no call if the model cannot change the outcome
- [x] Run budget; overflow is deferred, never guessed
- [x] Static system prompt first; the user message carries passages only
- [x] Sentence-window chunks, top-3, hard character budget, whitespace collapsed, no labels
- [x] 4-field JSON schema via `BeanOutputConverter`, evidence first, constrained decoding
- [x] `temperature 0`, `num-predict` cap, `num-ctx 2048`, `keep-alive`
- [x] Lazy, once-per-version, batched embeddings; file-scoped `$vectorSearch`; vectors never returned
- [x] Deterministic validation of every model claim; conservative date bounds
- [x] Exact token accounting per run (`ChatResponse` usage), cache hits, avoided calls
- [x] Versioned cache keys; shadow verification before trusting the cache
