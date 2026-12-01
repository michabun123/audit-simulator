package com.mnjlabs.auditsim.extraction;

import java.util.Map;

/** A model running inside the closed network. Implementations must never call external services. */
public interface LocalModelClient {

    record Reply(String content, int promptTokens, int completionTokens) {
    }

    Reply complete(String system, String user, Map<String, Object> jsonSchema);

    String modelName();

    class ModelUnavailableException extends RuntimeException {
        public ModelUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
