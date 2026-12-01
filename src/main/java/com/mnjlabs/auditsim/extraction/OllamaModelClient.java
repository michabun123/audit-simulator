package com.mnjlabs.auditsim.extraction;

import com.fasterxml.jackson.databind.JsonNode;
import com.mnjlabs.auditsim.config.AuditProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;

/**
 * Local model via Ollama's /api/chat with structured output (JSON schema) and temperature 0.
 * Plain RestClient instead of a framework: one endpoint, explicit request, exact token counts.
 */
@Component
public class OllamaModelClient implements LocalModelClient {

    private final RestClient http;
    private final String model;

    public OllamaModelClient(AuditProperties props, RestClient.Builder builder) {
        this.model = props.model().name();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build());
        factory.setReadTimeout(props.model().timeout());
        this.http = builder.baseUrl(props.model().baseUrl()).requestFactory(factory).build();
    }

    @Override
    public Reply complete(String system, String user, Map<String, Object> jsonSchema) {
        Map<String, Object> body = Map.of(
                "model", model,
                "stream", false,
                "format", jsonSchema,
                "options", Map.of("temperature", 0, "num_predict", 250),
                "messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)));
        try {
            JsonNode r = http.post().uri("/api/chat").contentType(MediaType.APPLICATION_JSON).body(body)
                    .retrieve().body(JsonNode.class);
            if (r == null || r.path("message").path("content").isMissingNode()) {
                throw new ModelUnavailableException("Empty reply from model", null);
            }
            return new Reply(r.path("message").path("content").asText(), r.path("prompt_eval_count").asInt(0),
                    r.path("eval_count").asInt(0));
        } catch (RestClientException e) {
            throw new ModelUnavailableException("Local model not reachable: " + e.getMessage(), e);
        }
    }

    @Override
    public String modelName() {
        return model;
    }
}
