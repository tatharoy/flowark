package com.flowark.model.agent;

import com.flowark.model.agent.AgentEnums.ErrorCode;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/** Building blocks shared by the agent contracts (docs/schema/agents/common.schema.json). */
public final class AgentCommon {

    private AgentCommon() {
    }

    @Schema(description = "The time window an investigation or check covers (UTC).")
    public record Window(
            @Schema(description = "Start of the window.", example = "2026-11-05T09:00:00Z") Instant from,
            @Schema(description = "End of the window.", example = "2026-11-05T10:00:00Z") Instant to) {
    }

    @Schema(description = "Tokens in and out.")
    public record Tokens(
            @Schema(description = "Tokens sent to the model.", example = "1200") long input,
            @Schema(description = "Tokens the model produced.", example = "180") long output) {
    }

    @Schema(description = "Where a piece of evidence came from.")
    public record Source(
            @Schema(description = "Tool name.", example = "Splunk") String tool,
            @Schema(description = "What was read: query, trace, monitor, problem, dashboard or connection.",
                    example = "query") String kind,
            @Schema(description = "Id of the Flowark query or dashboard reference that was run.",
                    example = "q-payment-splunk") String queryId) {
    }

    @Schema(description = "Who to contact about an external system, from the system's externalInfo.")
    public record Contact(
            @Schema(description = "Owning team.", example = "Customer 360") String ownerTeam,
            @Schema(description = "Point of contact.", example = "oncall@example.com") String pointOfContact,
            @Schema(description = "Escalation channel.", example = "#cust-360-oncall") String escalationChannel,
            @Schema(description = "Documentation link.", example = "https://docs.example.com/customer-api")
            String docsUrl,
            @Schema(description = "Service level agreement.", example = "99.9%") String sla,
            @Schema(description = "The system's status page.", example = "https://status.example.com")
            String statusPageUrl) {
    }

    @Schema(description = "Why a system could not be checked. Shown as grey Unknown, never red.")
    public record CheckError(
            @Schema(description = "Normalised error code.") ErrorCode code,
            @Schema(description = "What happened, for example Splunk: 401, token expired.",
                    example = "Splunk: unavailable") String message) {
    }

    @Schema(description = "Budgets of one run. Time and reads come from Settings; turns and tokens come from the "
            + "agent-service configuration, so they are optional here.")
    public record Limits(
            @Schema(description = "Time per investigation, in seconds.", example = "60") int timeSeconds,
            @Schema(description = "Tool reads per investigation.", example = "40") int reads,
            @Schema(description = "Orchestrator turn limit; the agent default applies when absent.", example = "12")
            Integer orchestratorMaxTurns,
            @Schema(description = "Orchestrator token limit; the agent default applies when absent.",
                    example = "60000") Integer orchestratorMaxTokens,
            @Schema(description = "Turn limit per subagent; the agent default applies when absent.", example = "6")
            Integer subagentMaxTurns,
            @Schema(description = "Token limit per subagent; the agent default applies when absent.",
                    example = "20000") Integer subagentMaxTokens) {
    }

    @Schema(description = "How one tool can be read. Never holds a secret, only a reference into the secret store.")
    public record Connector(
            @Schema(description = "Tool name.", example = "Splunk") String tool,
            @Schema(description = "CLI or MCP.") Transport transport,
            @Schema(description = "Read operations this tool supports.") List<Operation> capabilities,
            @Schema(description = "Searches at a time against this tool.", example = "3") Integer maxConcurrent,
            @Schema(description = "Optional rate cap per minute.", example = "60") Integer rateLimitPerMinute,
            @Schema(description = "Pinned CLI version.", example = "1.2.0") String cliVersion,
            @Schema(description = "MCP server address.", example = "https://dt-mcp.internal.example") String mcpUrl,
            @Schema(description = "Reference into the organization's secret store. Never the secret itself.",
                    example = "vault:secret/flowark/splunk-ro") String secretRef,
            @Schema(description = "The tool's vendor from its own vendor field; it picks the adapter. Without it the "
                    + "adapter is found by the tool name.", example = "dynatrace") String vendor) {
    }

    @Schema(description = "Model per role; a missing role uses the agent-service default.")
    public record ModelChoice(
            @Schema(description = "Orchestrator model.", example = "claude-sonnet-5-5") String orchestrator,
            @Schema(description = "Log agent model.", example = "claude-haiku-5-5") String log,
            @Schema(description = "Trace agent model.", example = "claude-haiku-5-5") String trace,
            @Schema(description = "Health agent model.", example = "claude-haiku-5-5") String health) {
    }

    @Schema(description = "A query Flowark's dialect built, to be run as it is. Agents never write vendor queries.")
    public record QueryRef(
            @Schema(description = "Id of the query.", example = "q-payment-splunk") String queryId,
            @Schema(description = "Tool the query is for.", example = "Splunk") String tool,
            @Schema(description = "Query text in the tool's own syntax.",
                    example = "index=\"payments\" correlationId=\"ord-2026-7f3a\"") String query,
            @Schema(description = "The deep link into the tool for the same search.",
                    example = "https://splunk.example.com/en-US/app/search/search?q=...") String url) {
    }

    @Schema(description = "A dashboard the agents may read.")
    public record DashboardRef(
            @Schema(description = "Display name.", example = "Kafka lag") String name,
            @Schema(description = "Tool that serves it.", example = "Grafana") String tool,
            @Schema(description = "Machine-readable reference such as a Grafana uid.", example = "kafka-lag-uid")
            String ref,
            @Schema(description = "Dashboard address.", example = "https://grafana.example.com/d/kafka-lag-uid")
            String url) {
    }
}
