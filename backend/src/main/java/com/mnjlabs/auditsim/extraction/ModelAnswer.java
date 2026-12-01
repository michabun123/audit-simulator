package com.mnjlabs.auditsim.extraction;

/**
 * The model's structured output (Spring AI {@code BeanOutputConverter} derives the JSON schema from this record).
 * <p>
 * Minimal by design — every key is repeated in every response, so each one costs output tokens on every call:
 * {@code found} is derived ({@code quote} not blank) and the passage index is not needed (the validator locates the
 * quote itself). Component ORDER is deliberate: evidence (quote) first, details after — a small model that writes
 * the quote before anything else is markedly more accurate. Empty strings mean "not stated".
 */
public record ModelAnswer(String quote, String company, String validFrom, String validTo) {

    public boolean found() {
        return quote != null && !quote.isBlank();
    }
}
