package com.flowark.model.agent;

import com.flowark.model.agent.AgentCommon.CheckError;
import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentCommon.Contact;
import com.flowark.model.agent.AgentCommon.DashboardRef;
import com.flowark.model.agent.AgentCommon.Limits;
import com.flowark.model.agent.AgentCommon.ModelChoice;
import com.flowark.model.agent.AgentCommon.QueryRef;
import com.flowark.model.agent.AgentCommon.Source;
import com.flowark.model.agent.AgentCommon.Tokens;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums.CheckKind;
import com.flowark.model.agent.AgentEnums.Confidence;
import com.flowark.model.agent.AgentEnums.ErrorCode;
import com.flowark.model.agent.AgentEnums.EventType;
import com.flowark.model.agent.AgentEnums.FallbackReason;
import com.flowark.model.agent.AgentEnums.IdentifierRole;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Signal;
import com.flowark.model.agent.AgentEnums.Status;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AgentEnums.Verdict;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * Messages between the API, the agent service, the orchestrator and the subagents
 * (docs/schema/agents: run, adapter, agents, answer, events, log-entry).
 */
public final class AgentMessages {

    private AgentMessages() {
    }

    @Schema(description = "Optional pre-filled scope, for example from \"Investigate this\" in Flow Pulse.")
    public record Hints(
            @Schema(description = "Identifier to look for.", example = "ord-2026-7f3a") String identifier,
            @Schema(description = "Workflow to look at.", example = "1") Long workflowId,
            @Schema(description = "System to look at.", example = "2") Long systemId) {
    }

    @Schema(description = "API to agent service: start one run of the orchestrator.")
    public record RunRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id, the X-Flowark-Request id.", example = "run-7f3a") String runId,
            @Schema(description = "Product the question is about.", example = "1") long productId,
            @Schema(description = "Environment id.", example = "3") long environmentId,
            @Schema(description = "Environment name.", example = "production") String environment,
            @Schema(description = "The user's question in plain words.", example = "what happened to ord-2026-7f3a?")
            String question,
            @Schema(description = "Time window to look at.") Window window,
            @Schema(description = "Signed short-lived token that carries the user's permissions; sent back as a "
                    + "bearer token on every callback.", example = "eyJhbGciOiJIUzI1NiJ9.e30.sig") String runToken,
            @Schema(description = "Base URL of the Flowark API for the callbacks.",
                    example = "http://flowark-api:8080") String callbackBaseUrl,
            @Schema(description = "Budgets of the run.") Limits limits,
            @Schema(description = "How each tool can be read, without secrets.") List<Connector> connectors,
            @Schema(description = "Model per role; the agent default applies when absent.") ModelChoice models,
            @Schema(description = "Optional pre-filled scope.") Hints hints,
            @Schema(description = "The query of the saved prompt that was asked; absent for an ordinary question.")
            QueryMessages.SavedQuery savedQuery) {

        /** A run without a saved query. */
        public RunRequest(String version, String runId, long productId, long environmentId, String environment,
                          String question, Window window, String runToken, String callbackBaseUrl, Limits limits,
                          List<Connector> connectors, ModelChoice models, Hints hints) {
            this(version, runId, productId, environmentId, environment, question, window, runToken, callbackBaseUrl,
                    limits, connectors, models, hints, null);
        }
    }

    @Schema(description = "A read the agent asks a vendor adapter to make.")
    public record AdapterRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Plan step this read belongs to.", example = "s2") String stepId,
            @Schema(description = "The read operation.") Operation operation,
            @Schema(description = "Tool to read.", example = "Splunk") String tool,
            @Schema(description = "Flowark's query text, run as it is.", example = "index=\"payments\"") String query,
            @Schema(description = "Trace id for get_trace.", example = "4bf92f3577b34da6") String traceId,
            @Schema(description = "Service names for list_problems and service_health.") List<String> services,
            @Schema(description = "Dashboard reference for get_dashboard.", example = "kafka-lag-uid")
            String dashboardRef,
            @Schema(description = "Panel name for run_panel_query.", example = "lag orders.created") String panel,
            @Schema(description = "Time window.") Window window,
            @Schema(description = "Dashboard variables.") Map<String, String> variables,
            @Schema(description = "Row cap.", example = "50") Integer maxRows) {
    }

    @Schema(description = "Why an adapter read failed.")
    public record AdapterError(
            @Schema(description = "Normalised code.") ErrorCode code,
            @Schema(description = "Message.", example = "Splunk: 401, token expired") String message,
            @Schema(description = "True for timeouts, 429 and 5xx.", example = "false") Boolean retryable) {
    }

    @Schema(description = "A vendor adapter's result, normalised whatever the transport.")
    public record AdapterResult(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Plan step.", example = "s2") String stepId,
            @Schema(description = "Operation that was run.") Operation operation,
            @Schema(description = "Tool that was read.", example = "Splunk") String tool,
            @Schema(description = "CLI or MCP.") Transport transport,
            @Schema(description = "Result rows; masked before a model sees them.") List<Map<String, Object>> rows,
            @Schema(description = "Matches in the tool, which may exceed the rows returned.", example = "1")
            Integer count,
            @Schema(description = "True when rows were cut off.", example = "false") boolean truncated,
            @Schema(description = "Duration of the read.", example = "420") long durationMs,
            @Schema(description = "The error, when the read failed.") AdapterError error) {
    }

    @Schema(description = "One step of the orchestrator's plan.")
    public record PlanStep(
            @Schema(description = "Step id.", example = "s1") String id,
            @Schema(description = "System the step looks at.", example = "1") long systemId,
            @Schema(description = "What the step reads.") Signal signal,
            @Schema(description = "Step ids that must finish first.") List<String> dependsOn,
            @Schema(description = "Parallel group; steps with the same group run together.", example = "0")
            Integer group) {
    }

    @Schema(description = "The orchestrator's plan: which systems and signals, and what runs in parallel.")
    public record Plan(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "One-line summary of the plan.", example = "Read the entry system, then fan out.")
            String summary,
            @Schema(description = "The steps.") List<PlanStep> steps) {
    }

    @Schema(description = "Budgets for one subagent task.")
    public record Budgets(
            @Schema(description = "Reads allowed.", example = "3") int reads,
            @Schema(description = "Turn limit.", example = "6") int maxTurns,
            @Schema(description = "Token limit, in and out.", example = "20000") int maxTokens,
            @Schema(description = "Time limit in seconds.", example = "30") Integer timeSeconds) {
    }

    @Schema(description = "Orchestrator to subagent: one narrow job for one system and signal.")
    public record SubagentTask(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Plan step.", example = "s2") String stepId,
            @Schema(description = "System to check.", example = "2") long systemId,
            @Schema(description = "System name.", example = "Payment API") String systemName,
            @Schema(description = "What to read.") Signal signal,
            @Schema(description = "internal or external.", example = "internal") String boundary,
            @Schema(description = "Flowark queries to run as they are.") List<QueryRef> queries,
            @Schema(description = "Dashboards to read.") List<DashboardRef> dashboards,
            @Schema(description = "Log text that means success.") List<String> successIndicators,
            @Schema(description = "Log text that means failure.") List<String> failureIndicators,
            @Schema(description = "Status codes the workflow defines as success; one in a log line confirms an OK row.",
                    example = "[200, 201]") List<Integer> successCodes,
            @Schema(description = "Time window.") Window window,
            @Schema(description = "Budgets of the task.") Budgets budgets) {
    }

    @Schema(description = "A subagent's typed result for one system. Never prose only.")
    public record Finding(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Plan step.", example = "s2") String stepId,
            @Schema(description = "System id.", example = "2") long systemId,
            @Schema(description = "System name.", example = "Payment API") String systemName,
            @Schema(description = "What was read.") Signal signal,
            @Schema(description = "Result.") Status status,
            @Schema(description = "How sure the claim is.") Confidence confidence,
            @Schema(description = "The error or cause as seen.", example = "Fraud check timed out after 30 s")
            String reason,
            @Schema(description = "One-line summary.", example = "Payment API failed the charge.") String summary,
            @Schema(description = "Masked evidence lines, quoted data.") List<String> evidence,
            @Schema(description = "Where the evidence came from.") List<Source> sources,
            @Schema(description = "Ids of the Flowark links that stay in the row.") List<String> linkIds,
            @Schema(description = "Why the system could not be checked.") CheckError checkError,
            @Schema(description = "Tokens the subagent used.") Tokens tokens,
            @Schema(description = "Contact of an external system's owner.") Contact contact,
            @Schema(description = "For an external system: the caller system the finding was observed from.",
                    example = "Order API") String observedFrom,
            @Schema(description = "One entry per check of a combined question.") List<Check> checks,
            @Schema(description = "The saved query that gave this finding.") QueryRun run) {

        /** A finding of a single check, without a saved query. */
        public Finding(String version, String runId, String stepId, long systemId, String systemName, Signal signal,
                       Status status, Confidence confidence, String reason, String summary, List<String> evidence,
                       List<Source> sources, List<String> linkIds, CheckError checkError, Tokens tokens,
                       Contact contact, String observedFrom) {
            this(version, runId, stepId, systemId, systemName, signal, status, confidence, reason, summary, evidence,
                    sources, linkIds, checkError, tokens, contact, observedFrom, null, null);
        }
    }

    @Schema(description = "The result of one kind of check for a system.")
    public record Check(
            @Schema(description = "What was checked.") CheckKind kind,
            @Schema(description = "Result of this check.") Status status,
            @Schema(description = "Short value.", example = "840 ms") String value,
            @Schema(description = "Short note.", example = "3 times yesterday") String note,
            @Schema(description = "Id of the Flowark link of this check.", example = "q-payment") String linkId,
            @Schema(description = "Address of this check in the tool.",
                    example = "https://abc12345.apps.dynatrace.com/ui") String url) {
    }

    @Schema(description = "The saved query behind a finding, for Show query.")
    public record QueryRun(
            @Schema(description = "Key of the prompt.", example = "p-4f1c2a9b7d3e4a10") String promptKey,
            @Schema(description = "What ran.", example = "fetch logs") String query,
            @Schema(description = "Rows it returned.", example = "3") int rows,
            @Schema(description = "Time it took, in milliseconds.", example = "800") long durationMs,
            @Schema(description = "The tool's message when it failed.", example = "Unknown field",
                    nullable = true) String error) {
    }

    @Schema(description = "One button of a clarifying question.")
    public record ClarifyOption(
            @Schema(description = "Option id.", example = "prod") String id,
            @Schema(description = "Button label.", example = "production") String label) {
    }

    @Schema(description = "A clarifying question, shown with buttons. The orchestrator may ask several in one run (at most "
            + "four), one at a time, each narrowing the question toward a query that is easy to run.")
    public record Clarification(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "The question.", example = "Which environment?") String question,
            @Schema(description = "Two to six buttons.") List<ClarifyOption> options,
            @Schema(description = "Position of this question in the run, from 1.", example = "2") Integer index,
            @Schema(description = "The most questions the run may ask.", example = "4") Integer max,
            @Schema(description = "True when the user may also type an answer instead of choosing a button "
                    + "(\"Something else\").", example = "true") Boolean allowText) {

        /** A question without a position, as the first contract version had it. */
        public Clarification(String version, String runId, String question, List<ClarifyOption> options) {
            this(version, runId, question, options, null, null, null);
        }
    }

    @Schema(description = "The user's answer to a clarifying question: the chosen button, or typed text.")
    public record ClarificationAnswer(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Id of the chosen option; `other` when the user typed an answer instead.",
                    example = "prod") String optionId,
            @Schema(description = "The typed answer, at most 300 characters. Free text from the user: tags are stripped, "
                    + "it is never logged.", example = "the nightly settlement batch")
            @Size(max = 300) String text) {

        /** A button answer, as the first contract version had it. */
        public ClarificationAnswer(String version, String runId, String optionId) {
            this(version, runId, optionId, null);
        }
    }

    @Schema(description = "The final answer: headline, cause, impact and one row per system.")
    public record Answer(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Headline.", example = "Order ord-2026-7f3a failed at Payment API") String headline,
            @Schema(description = "Likely cause.", example = "The fraud check timed out.") String cause,
            @Schema(description = "Impact.", example = "The order was not charged.") String impact,
            @Schema(description = "How sure the cause is.") Confidence causeConfidence,
            @Schema(description = "One row per system, in flow order.") List<Finding> systems,
            @Schema(description = "Suggested follow-ups.") List<String> followUps,
            @Schema(description = "Assumptions the answer made.") List<String> assumptions,
            @Schema(description = "What the question was resolved to (identifier, workflow, system, environment, window), "
                    + "so the UI can show the same links as the fields form for the same scope.") AnswerScope scope,
            @Schema(description = "The overall result, computed in code from the rows: failed, success or unclear.")
            Verdict verdict,
            @Schema(description = "One line on how the request moved through the systems and where a span failed, from "
                    + "the trace. Absent when no trace was read.",
                    example = "Trace: Order Gateway → Product API → Fulfillment Worker. No span failed.")
            @Size(max = 400) String flow) {
    }

    @Schema(description = "What a question was resolved to: the same parameters the fields form of Investigate takes.")
    public record AnswerScope(
            @Schema(description = "Identifier looked for.", example = "ord-2026-7f3a") String identifier,
            @Schema(description = "Workflow looked at.", example = "1") Long workflowId,
            @Schema(description = "System looked at.", example = "2") Long systemId,
            @Schema(description = "Environment id.", example = "3") Long environmentId,
            @Schema(description = "Time window that was read.") Window window,
            @Schema(description = "What kind of identifier it is: the fields form uses the same kind, so it shows the same "
                    + "links.") IdentifierRole identifierRole,
            @Schema(description = "The correlation id the agent followed: found in the first systems' log lines and used, "
                    + "exactly, for the systems that returned nothing.", example = "ui-zfsjp8yt") String correlationId) {
    }

    @Schema(description = "Tokens used by one agent role.")
    public record AgentUsage(
            @Schema(description = "orchestrator, log, trace or health.", example = "log") String agent,
            @Schema(description = "Model used.", example = "claude-haiku-5-5") String model,
            @Schema(description = "Tokens in and out.") Tokens tokens) {
    }

    @Schema(description = "Cost of a run and where the figure came from.")
    public record Cost(
            @Schema(description = "Amount.", example = "0.11") double amount,
            @Schema(description = "Currency code.", example = "USD") String currency,
            @Schema(description = "gateway or price_list.", example = "price_list") String source) {
    }

    @Schema(description = "What a run used: tokens, reads and cost. Shown under the answer, logged, never stored.")
    public record Usage(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Total tokens.") Tokens total,
            @Schema(description = "Tokens per agent role.") List<AgentUsage> agents,
            @Schema(description = "Tool reads used.", example = "5") int reads,
            @Schema(description = "Cost.") Cost cost) {
    }

    @Schema(description = "One server-sent event. The data object depends on the type: plan, progress, "
            + "system_result (a Finding), clarify, answer, usage, fallback or error.")
    public record StreamEvent(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "Sequence number, from 0.", example = "2") long seq,
            @Schema(description = "Event type.") EventType type,
            @Schema(description = "The event payload; its shape is given by the type.") Object data) {
    }

    @Schema(description = "One step of a run in the agent trail: a model call, a call to the Flowark API, a subagent, a tool "
            + "call or one attempt of it. Children point at their parent.")
    public record TraceSpan(
            @Schema(description = "Span id, unique in the run.", example = "s4") String id,
            @Schema(description = "The parent span; absent at the top of the run.", example = "s2") String parentId,
            @Schema(description = "request, orchestrator, clarify, flowark_api, subagent, tool or attempt.",
                    example = "tool") String kind,
            @Schema(description = "What the step was.", example = "Splunk: search_logs") String name,
            @Schema(description = "orchestrator, log, trace or health.", example = "log") String agent,
            @Schema(description = "The model of a model call.", example = "claude-sonnet-5-5") String model,
            @Schema(description = "How a subagent judged: code (no AI) or model.", example = "code") String judge,
            @Schema(description = "Milliseconds after the request arrived.", example = "8520") long startMs,
            @Schema(description = "How long the step took, in milliseconds.", example = "520") long durationMs,
            @Schema(description = "Tokens of a model call.") Tokens tokens,
            @Schema(description = "Cost of a model call.", example = "0.006") Double cost,
            @Schema(description = "ok, failed, timeout, refused, skipped or cancelled.", example = "ok") String status,
            @Schema(description = "What went wrong.", example = "Splunk: timed out") String error,
            @Schema(description = "Attempt number of a retried read.", example = "2") Integer attempt,
            @Schema(description = "The exact CLI command, never a secret.",
                    example = "splunkctl search export 'search index=orders' --yes --output json") String command,
            @Schema(description = "Exit code of the CLI.", example = "0") Integer exitCode,
            @Schema(description = "Rows a read returned.", example = "3") Integer rows,
            @Schema(description = "What the step was given, PII-masked (logging level full).",
                    example = "What happened to order ORD-1?") String input,
            @Schema(description = "What the step gave back, PII-masked (logging level full).",
                    example = "ok: 3 log lines, no errors") String output) {
    }

    @Schema(description = "Payload of a trace event: the agent trail of one run, sent once when it ends. Nothing is stored.")
    public record TraceData(
            @Schema(description = "answered, failed, timed_out, cancelled or fallback.", example = "answered") String status,
            @Schema(description = "Why the run ended when it did not answer.", example = "The time limit was reached.")
            String reason,
            @Schema(description = "When the request arrived (UTC).", example = "2026-11-05T09:30:00Z") String startedAt,
            @Schema(description = "Total time, in milliseconds.", example = "41200") long durationMs,
            @Schema(description = "Tokens of the whole run.") Tokens tokens,
            @Schema(description = "Cost of the whole run.", example = "0.04") Double cost,
            @Schema(description = "Tool reads used.", example = "4") int reads,
            @Schema(description = "Reads allowed.", example = "40") Integer readsLimit,
            @Schema(description = "Time allowed, in milliseconds.", example = "90000") Long timeLimitMs,
            @Schema(description = "metadata or full (masked text included).", example = "full") String level,
            @Schema(description = "The steps, parent before child.") List<TraceSpan> spans) {
    }

    @Schema(description = "Payload of a fallback event: the AI could not be used, the links are shown instead.")
    public record FallbackData(
            @Schema(description = "Why.") FallbackReason reason,
            @Schema(description = "Message for the user.", example = "AI query failed, check directly") String message,
            @Schema(description = "The MVP investigation result with the links.") Object result) {
    }

    @Schema(description = "API to agent service: try one read through a connector (Settings → Connectors, Test read), "
            + "or, with a query, run that log search once to see whether it finds anything (Attributes & Tools, Check "
            + "all systems).")
    public record ConnectorTestRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Id of this test, for the logs.", example = "test-7f3a") String runId,
            @Schema(description = "The connector to try, without any secret.") Connector connector,
            @Schema(description = "Window to read; the last 15 minutes when absent.") Window window,
            @Schema(description = "A log search in the tool's own language, run as it is in place of the fixed probe. "
                    + "Left out for a plain test read.", example = "fetch logs | filter k8s.deployment.name == \"payment-api\"",
                    nullable = true) String query) {

        /** A plain test read: the fixed probe of the vendor. */
        public ConnectorTestRequest(String version, String runId, Connector connector, Window window) {
            this(version, runId, connector, window, null);
        }
    }

    @Schema(description = "Agent service to API: whether one read through the connector worked. Never carries a secret.")
    public record ConnectorTestResult(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Id of the test.", example = "test-7f3a") String runId,
            @Schema(description = "True when the read worked.", example = "true") boolean ok,
            @Schema(description = "What happened in a sentence.", example = "Dynatrace: read worked (1 row)") String message,
            @Schema(description = "Duration in milliseconds.", example = "420") long durationMs,
            @Schema(description = "Rows the read returned, when it worked: at most 1. With a query, 0 means the search "
                    + "found nothing.", example = "1") Integer rows,
            @Schema(description = "How many records the query matched, when the tool says.", example = "42",
                    nullable = true) Integer matches) {

        /** A result without a match count. */
        public ConnectorTestResult(String version, String runId, boolean ok, String message, long durationMs, Integer rows) {
            this(version, runId, ok, message, durationMs, rows, null);
        }
    }

    @Schema(description = "One structured AI log line (JSON on stdout). Nothing is stored in Flowark.")
    public record LogEntry(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "run-7f3a") String runId,
            @Schema(description = "model_call, tool_call, validation_failure, retry, run, plan, error or answer.",
                    example = "tool_call") String kind,
            @Schema(description = "Logging level: metadata or full.", example = "full") String level,
            @Schema(description = "Step.", example = "s2") String step,
            @Schema(description = "Agent role.", example = "log") String agent,
            @Schema(description = "Model.", example = "claude-haiku-5-5") String model,
            @Schema(description = "Tool.", example = "Splunk") String tool,
            @Schema(description = "Status.", example = "ok") String status,
            @Schema(description = "Tokens.") Tokens tokens,
            @Schema(description = "Duration in milliseconds.", example = "420") Long durationMs,
            @Schema(description = "Prompt, reply or masked tool output; only at level full.", example = "rows=1")
            String content) {
    }
}
