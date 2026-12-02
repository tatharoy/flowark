package com.flowark.model.settings;

import io.swagger.v3.oas.annotations.media.Schema;

/** The "Test read" of a connector. Shown once, never stored. */
@Schema(description = "Result of a test read through a connector: one small read, to check the credential and the address. "
        + "Shown once and never stored. A failure is a normal answer (ok false), not an error response.")
public record ConnectorTestResult(
        @Schema(description = "True when the read worked.", example = "true") boolean ok,
        @Schema(description = "What happened in a sentence, without any secret.", example = "Dynatrace: read worked (1 row)")
        String message,
        @Schema(description = "How long the test took, in milliseconds.", example = "420") long durationMs) {
}
