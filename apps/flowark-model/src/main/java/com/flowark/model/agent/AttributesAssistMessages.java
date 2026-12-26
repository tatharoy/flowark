package com.flowark.model.agent;

import com.flowark.model.agent.AgentMessages.Usage;
import com.flowark.model.attributes.AssistExchange;
import com.flowark.model.attributes.AssistQuestion;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** The attributes assistant between the API and the agent service (`docs/schema/agents/attributes.schema.json`). */
public final class AttributesAssistMessages {

    private AttributesAssistMessages() {
    }

    @Schema(description = "An environment, tool, platform or system of the product, with the fields stored on it.")
    public record AssistNamed(
            @Schema(description = "Id.", example = "10") Long id,
            @Schema(description = "Name.", example = "AKS payments") String name,
            @Schema(description = "Type of a platform or system, category of a tool.", example = "kubernetes") String kind,
            @Schema(description = "Vendor of a tool.", example = "splunk") String vendor,
            @Schema(description = "Platform of a system.", example = "10") Long platformId,
            @Schema(description = "Stored fields as name=value, with @environment when scoped.",
                    example = "[\"service=order-api\"]") List<String> fields) {
    }

    @Schema(description = "A field the rule-based detector read from the sample, and where it would save it.")
    public record AssistDetected(
            @Schema(description = "Field name.", example = "kube_cluster_name") String name,
            @Schema(description = "Value in the sample.", example = "dev_aks") String value,
            @Schema(description = "What it means.", example = "cluster") String role,
            @Schema(description = "product, environment, platform, system or workflow.", example = "platform") String level,
            @Schema(description = "Name of that object.", example = "AKS payments") String ownerName) {
    }

    @Schema(description = "API to agent service: one turn of the attributes assistant.")
    public record AttributesAssistRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Id of this turn, for the logs.", example = "attr-1") String runId,
            @Schema(description = "Model; the service's small model when absent.", example = "claude-haiku-5-5") String model,
            @Schema(description = "The pasted sample.") String sample,
            @Schema(description = "Environment of the sample.", example = "1") Long sampleEnvironmentId,
            @Schema(description = "System of the sample.", example = "100") Long sampleSystemId,
            @Schema(description = "Tool of the sample.", example = "1") Long sampleToolId,
            @Schema(description = "The product's environments.") List<AssistNamed> environments,
            @Schema(description = "The product's tools.") List<AssistNamed> tools,
            @Schema(description = "The product's platforms.") List<AssistNamed> platforms,
            @Schema(description = "The product's systems.") List<AssistNamed> systems,
            @Schema(description = "What the rule-based detector read.") List<AssistDetected> detected,
            @Schema(description = "Questions so far with the answers.") List<AssistExchange> history) {
    }

    @Schema(description = "One change the model proposes; ids are those of the request.")
    public record AssistChange(
            @Schema(description = "product, environment, platform or system.", example = "platform") String ownerType,
            @Schema(description = "Id of that object.", example = "10") Long ownerId,
            @Schema(description = "Field name.", example = "kube_cluster_name") String name,
            @Schema(description = "Value.", example = "prod_aks") String value,
            @Schema(description = "What it means.", example = "cluster") String role,
            @Schema(description = "Environment, when the value differs per environment.", example = "3") Long environmentId,
            @Schema(description = "Tool, when it is that tool's own field.", example = "1") Long toolId) {
    }

    @Schema(description = "The changes to review.")
    public record AssistProposal(
            @Schema(description = "Changes.") List<AssistChange> changes,
            @Schema(description = "What was left out, with the reason.") List<String> skipped) {
    }

    @Schema(description = "Why the agent service could not answer.")
    public record AssistError(
            @Schema(description = "no_model or model_failed.", example = "no_model") String code,
            @Schema(description = "In a sentence.", example = "No AI model is set up for the agent service") String message) {
    }

    @Schema(description = "Agent service to API: one turn of the attributes assistant.")
    public record AttributesAssistTurn(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Id of the turn.", example = "attr-1") String runId,
            @Schema(description = "What was understood.") List<String> understood,
            @Schema(description = "A question.") AssistQuestion question,
            @Schema(description = "A proposal.") AssistProposal proposal,
            @Schema(description = "Tokens and cost.") Usage usage,
            @Schema(description = "Why there is no answer.") AssistError error) {
    }
}
