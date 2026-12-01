package com.mnjlabs.auditsim.extraction;

import com.mnjlabs.auditsim.config.AuditProperties;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * The local model through Spring AI's {@link ChatClient}.
 * <p>
 * Request shape (smallest that works): static system prompt + user message holding only the passages,
 * Ollama structured output ({@code format} = JSON schema → constrained decoding, no prose, no retries),
 * temperature 0, capped output. Defaults that never change per call — {@code num-ctx}, {@code keep-alive} — live in
 * {@code application.yml} ({@code spring.ai.ollama.chat.options.*}); per-call options below are merged over them.
 * <p>
 * Swapping the model server (vLLM via the OpenAI-compatible starter, another local runtime) is a starter + config
 * change; the extraction logic only sees {@link LocalModelClient}.
 */
@Component
public class SpringAiModelClient implements LocalModelClient {

    private final ChatClient chat;
    private final String model;
    private final int maxOutputTokens;

    public SpringAiModelClient(ChatClient.Builder builder, AuditProperties props) {
        // Built once from the auto-configured builder (Ollama base-url, timeouts, defaults from application.yml).
        this.chat = builder.build();
        this.model = props.model().name();
        this.maxOutputTokens = props.model().maxOutputTokens();
    }

    @Override
    public Reply complete(String system, String user, Map<String, Object> jsonSchema) {
        try {
            ChatResponse response = chat.prompt()
                    // Static instructions first → identical prefix on every call (KV/prefix cache reuse).
                    .system(system)
                    // Per-call payload: numbered passages only — nothing else varies between calls.
                    .user(user)
                    .options(OllamaChatOptions.builder()
                            // Explicit model: part of the cache key, so the call must use exactly this one.
                            .model(model)
                            // Constrained decoding against the schema: output is always parseable JSON, minimal keys.
                            .format(jsonSchema)
                            // Extraction, not creativity: deterministic and repeatable (cacheable) answers.
                            .temperature(0.0)
                            // Hard cap on output tokens: bounds latency and cost of a runaway generation.
                            .numPredict(maxOutputTokens)
                            .build())
                    .call()
                    // chatResponse() (not content()) to keep the metadata with exact token usage.
                    .chatResponse();
            // A reply without text is unusable; treat as unavailable rather than as "no evidence".
            if (response == null || response.getResult() == null || response.getResult().getOutput().getText() == null) {
                throw new ModelUnavailableException("Empty reply from model", null);
            }
            // Exact token accounting from the model server (prompt_eval_count / eval_count for Ollama).
            Usage usage = response.getMetadata().getUsage();
            return new Reply(response.getResult().getOutput().getText(),
                    usage != null && usage.getPromptTokens() != null ? usage.getPromptTokens() : 0,
                    usage != null && usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0);
        } catch (ModelUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            // Connection/timeout errors become a typed failure: callers degrade to UNKNOWN, never to a guess.
            throw new ModelUnavailableException("Local model not reachable: " + e.getMessage(), e);
        }
    }

    @Override
    public String modelName() {
        return model;
    }
}
