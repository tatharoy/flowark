package com.flowark.model.agent;

import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.enums.BlankChoice;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;

/** Messages between the API and the agent service about the query behind a saved prompt. */
public final class QueryMessages {

    private QueryMessages() {
    }

    @Schema(description = "The stored query of the prompt that was asked, with its values already filled in.")
    public record SavedQuery(
            @Schema(description = "Key of the prompt.", example = "p-4f1c2a9b7d3e4a10") String promptKey,
            @Schema(description = "Name of the prompt.", example = "Most common errors") String name,
            @Schema(description = "Name of the tool that runs it.", example = "Dynatrace Logs") String tool,
            @Schema(description = "The query to run, as it is.", example = "fetch logs") String query,
            @Schema(description = "The system picked for the query.", example = "2") Long systemId,
            @Schema(description = "Its name.", example = "Product API") String systemName,
            @Schema(description = "The id picked for the query.", example = "abc") String identifier,
            @Schema(description = "When set, read nothing and answer with this sentence.",
                    example = "Product API has no service name") String problem) {
    }

    @Schema(description = "An application system of the product and the service name its logs carry.")
    public record QuerySystem(
            @Schema(description = "System name.", example = "Product API") String name,
            @Schema(description = "Service name.", example = "product-api") String serviceName) {
    }

    @Schema(description = "API to agent service: run a pasted query once and describe it.")
    public record QueryConvertRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Name of the tool.", example = "Dynatrace Logs") String tool,
            @Schema(description = "The query as pasted.", example = "fetch logs") String query,
            @Schema(description = "How to read the tool, without any secret.") Connector connector,
            @Schema(description = "Window to read.") Window window,
            @Schema(description = "Application systems with their service names.") List<QuerySystem> systems,
            @Schema(description = "What each value should become.") Map<String, BlankChoice> choices,
            @Schema(description = "True to write the words again.", example = "false") Boolean again) {
    }

    @Schema(description = "Why a query could not be converted or tried.")
    public record QueryError(
            @Schema(description = "A sentence from the tool or the agent service.",
                    example = "Dynatrace: the field does not exist.") String error) {
    }

    @Schema(description = "API to agent service: run a filled query once and count its rows.")
    public record QueryTestRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Name of the tool.", example = "Dynatrace Logs") String tool,
            @Schema(description = "The query with its values filled in.", example = "fetch logs") String query,
            @Schema(description = "How to read the tool, without any secret.") Connector connector,
            @Schema(description = "Window to read.") Window window) {
    }
}
