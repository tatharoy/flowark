package com.flowark.model.agent;

import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentCommon.Contact;
import com.flowark.model.agent.AgentCommon.DashboardRef;
import com.flowark.model.agent.AgentCommon.QueryRef;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums.IdentifierRole;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The Flowark tools the API serves to the agents (docs/schema/agents/flowark-tools.schema.json).
 * Read-only views of Flowark data, built on the same services as the UI.
 */
public final class FlowarkTools {

    private FlowarkTools() {
    }

    @Schema(description = "Ask for the platforms, systems and workflows the user may see.")
    public record ListScopeRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Optional words to narrow by name or tag.", example = "payments") String query) {
    }

    @Schema(description = "An environment in scope.")
    public record ScopeEnvironment(
            @Schema(description = "Environment id.", example = "3") long id,
            @Schema(description = "Environment name.", example = "production") String name) {
    }

    @Schema(description = "A platform in scope.")
    public record ScopePlatform(
            @Schema(description = "Platform id.", example = "1") long id,
            @Schema(description = "Platform name.", example = "Kubernetes") String name,
            @Schema(description = "Platform type.", example = "kubernetes") String type) {
    }

    @Schema(description = "A system in scope.")
    public record ScopeSystem(
            @Schema(description = "System id.", example = "2") long id,
            @Schema(description = "System name.", example = "Payment API") String name,
            @Schema(description = "Coarse system type.", example = "application") String type,
            @Schema(description = "Platform the system runs on.", example = "1") Long platformId,
            @Schema(description = "internal or external.", example = "internal") String boundary,
            @Schema(description = "True when the user may see links only, no evidence.", example = "false")
            boolean restricted,
            @Schema(description = "Tags.") List<String> tags) {
    }

    @Schema(description = "A workflow in scope.")
    public record ScopeWorkflow(
            @Schema(description = "Workflow id.", example = "1") long id,
            @Schema(description = "Workflow name.", example = "Create Payment") String name,
            @Schema(description = "Description.", example = "Order to payment") String description,
            @Schema(description = "Systems of the workflow.") List<Long> systemIds) {
    }

    @Schema(description = "What the user may see, for resolving vague questions.")
    public record ListScopeResponse(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Environments of the product.") List<ScopeEnvironment> environments,
            @Schema(description = "Platforms.") List<ScopePlatform> platforms,
            @Schema(description = "Systems.") List<ScopeSystem> systems,
            @Schema(description = "Workflows.") List<ScopeWorkflow> workflows) {
    }

    @Schema(description = "Ask for one workflow with its connections.")
    public record GetWorkflowRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Workflow id.", example = "1") long workflowId) {
    }

    @Schema(description = "One call between two systems of a workflow, with what success and failure look like.")
    public record WorkflowConnection(
            @Schema(description = "Calling system.", example = "1") long fromSystemId,
            @Schema(description = "Called system.", example = "2") long toSystemId,
            @Schema(description = "Protocol.", example = "http") String protocol,
            @Schema(description = "sync or async.", example = "sync") String mode,
            @Schema(description = "Edge label.", example = "POST /payments") String label,
            @Schema(description = "Status codes that mean success.") List<Integer> successCodes,
            @Schema(description = "Status codes that mean failure.") List<Integer> errorCodes,
            @Schema(description = "Log text that means success.") List<String> successIndicators,
            @Schema(description = "Log text that means failure.") List<String> failureIndicators,
            @Schema(description = "Optional per-step success message.", example = "payment created")
            String successMessage,
            @Schema(description = "Field that carries the identifier.", example = "correlationId")
            String correlationField) {
    }

    @Schema(description = "Where a workflow starts.")
    public record WorkflowEntry(
            @Schema(description = "Entry system.", example = "1") long systemId,
            @Schema(description = "Entry type.", example = "http") String type,
            @Schema(description = "HTTP method.", example = "POST") String method,
            @Schema(description = "Endpoint, topic or cron expression.", example = "/api/v1/orders")
            String endpoint) {
    }

    @Schema(description = "A workflow: entry point, systems and connections.")
    public record GetWorkflowResponse(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Workflow id.", example = "1") long workflowId,
            @Schema(description = "Name.", example = "Create Payment") String name,
            @Schema(description = "Description.", example = "Order to payment") String description,
            @Schema(description = "Entry point.") WorkflowEntry entryPoint,
            @Schema(description = "Systems.") List<ScopeSystem> systems,
            @Schema(description = "Connections.") List<WorkflowConnection> connections) {
    }

    @Schema(description = "Ask for the exact queries Flowark builds for an investigation (modes A, B and C).")
    public record GetQueriesRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Identifier to look for.", example = "ord-2026-7f3a") String identifier,
            @Schema(description = "Workflow.", example = "1") Long workflowId,
            @Schema(description = "System.", example = "2") Long systemId,
            @Schema(description = "Region for multi-region environments.", example = "eastus") String region,
            @Schema(description = "Time window; defaults to the run's window.") Window window,
            @Schema(description = "Only errors.", example = "false") Boolean errorsOnly,
            @Schema(description = "Which kind of identifier it is: correlation_id or object_id. Absent keeps Flowark's "
                    + "default (a correlation id).") IdentifierRole identifierRole) {
    }

    @Schema(description = "The queries for one system.")
    public record SystemQueries(
            @Schema(description = "System id.", example = "2") long systemId,
            @Schema(description = "System name.", example = "Payment API") String systemName,
            @Schema(description = "True when only links may be shown.", example = "false") Boolean restricted,
            @Schema(description = "Queries per tool.") List<QueryRef> queries) {
    }

    @Schema(description = "A system without a usable query.")
    public record MissingQuery(
            @Schema(description = "System id.", example = "6") Long systemId,
            @Schema(description = "System name.", example = "Customer API") String systemName,
            @Schema(description = "Why.", example = "External system") String reason) {
    }

    @Schema(description = "Queries per system and tool, built by Flowark's dialects. Agents run them as they are.")
    public record GetQueriesResponse(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Investigation mode A, B or C.", example = "A") String mode,
            @Schema(description = "Environment name.", example = "production") String environment,
            @Schema(description = "Window used.") Window window,
            @Schema(description = "Queries per system.") List<SystemQueries> systems,
            @Schema(description = "Mode B: the single search over every system.") QueryRef aggregated,
            @Schema(description = "Queries that cover a whole workflow.") List<QueryRef> workflowQueries,
            @Schema(description = "Dashboards that can be read.") List<DashboardRef> dashboards,
            @Schema(description = "Systems without a query.") List<MissingQuery> missing) {
    }

    @Schema(description = "Ask for the context of one system.")
    public record GetSystemContextRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "System id.", example = "2") long systemId,
            @Schema(description = "Region.", example = "eastus") String region) {
    }

    @Schema(description = "A resolved field of a system's context.")
    public record ContextField(
            @Schema(description = "Tool the field is for.", example = "Splunk") String tool,
            @Schema(description = "Field name.", example = "index") String name,
            @Schema(description = "Role of the field.", example = "index") String role,
            @Schema(description = "Value.", example = "payments") String value,
            @Schema(description = "Layer the value came from.", example = "system") String source) {
    }

    @Schema(description = "A system's context: fields per tool, covering tools, region, dashboards, contact.")
    public record GetSystemContextResponse(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "System id.", example = "2") long systemId,
            @Schema(description = "System name.", example = "Payment API") String name,
            @Schema(description = "System type.", example = "application") String type,
            @Schema(description = "internal or external.", example = "internal") String boundary,
            @Schema(description = "Region.", example = "eastus") String region,
            @Schema(description = "Tools that cover the system.") List<String> tools,
            @Schema(description = "Resolved fields.") List<ContextField> fields,
            @Schema(description = "Dashboards of the system.") List<DashboardRef> dashboards,
            @Schema(description = "Contact for an external system.") Contact contact) {
    }

    @Schema(description = "Ask for the connectors of the run.")
    public record GetConnectorsRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId) {
    }

    @Schema(description = "How each tool can be read; never a secret, only its reference.")
    public record GetConnectorsResponse(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Connectors.") List<Connector> connectors) {
    }
}
