package com.mnjlabs.auditsim.extraction;

/** The model's structured output. Empty strings mean "not stated". */
public record ModelAnswer(boolean found, String company, String validFrom, String validTo, String quote, int passage) {
}
