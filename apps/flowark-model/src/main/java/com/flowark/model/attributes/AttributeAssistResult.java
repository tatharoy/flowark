package com.flowark.model.attributes;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "One turn of the attributes assistant: what it understood from the sample, then a question, or "
        + "the proposed changes for every platform and system, or why it could not answer. Nothing is saved.")
public record AttributeAssistResult(
        @Schema(description = "question, proposal or unavailable.", example = "question")
        String status,
        @Schema(description = "What the assistant understood, one point per line.")
        List<String> understood,
        @Schema(description = "The question, with status question.", nullable = true)
        AssistQuestion question,
        @Schema(description = "The proposed changes, with status proposal.")
        List<AssistedChange> changes,
        @Schema(description = "Systems or values left out, each with the reason.")
        List<String> skipped,
        @Schema(description = "Why there is no answer, with status unavailable: Links-Only product, agent service or "
                + "model not set up, reading off for the environment, spend cap reached, or the model failed.",
                example = "Reading is switched off for this environment (Settings, AI model)", nullable = true)
        String message,
        @Schema(description = "What this turn cost in USD; it counts against the monthly cap.", example = "0.0038",
                nullable = true)
        Double cost) {
}
