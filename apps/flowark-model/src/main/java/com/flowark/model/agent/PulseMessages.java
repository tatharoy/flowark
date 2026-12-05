package com.flowark.model.agent;

import com.flowark.model.agent.AgentCommon.CheckError;
import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentCommon.DashboardRef;
import com.flowark.model.agent.AgentCommon.Limits;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentMessages.Usage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Flow Pulse messages (docs/schema/agents/pulse.schema.json): scheduler to agent service and back. */
public final class PulseMessages {

    private PulseMessages() {
    }

    @Schema(description = "Business hours of a product.")
    public record BusinessHours(
            @Schema(description = "Days: mon to sun.") List<String> days,
            @Schema(description = "Start, HH:mm.", example = "08:00") String from,
            @Schema(description = "End, HH:mm.", example = "18:00") String to,
            @Schema(description = "IANA time zone.", example = "Europe/Berlin") String timeZone) {
    }

    @Schema(description = "One workflow step to check: count queries for its success and failure messages.")
    public record PulseStep(
            @Schema(description = "Step id.", example = "w1s1") String stepId,
            @Schema(description = "System id.", example = "2") long systemId,
            @Schema(description = "System name.", example = "Payment API") String systemName,
            @Schema(description = "Tool to read.", example = "Splunk") String tool,
            @Schema(description = "Count query for the success message.", example = "index=\"payments\" | stats count")
            String successQuery,
            @Schema(description = "Count query for the failure indicators.",
                    example = "index=\"payments\" level=ERROR | stats count") String failureQuery,
            @Schema(description = "For a scheduled workflow: its run window.", example = "02:00-03:00")
            String runWindow) {
    }

    @Schema(description = "A workflow to check.")
    public record PulseWorkflow(
            @Schema(description = "Workflow id.", example = "1") long workflowId,
            @Schema(description = "Name.", example = "Create Payment") String name,
            @Schema(description = "Steps.") List<PulseStep> steps) {
    }

    @Schema(description = "A dashboard to read.")
    public record PulseDashboard(
            @Schema(description = "System the dashboard belongs to.", example = "4") Long systemId,
            @Schema(description = "The dashboard.") DashboardRef dashboard) {
    }

    @Schema(description = "Java API scheduler to agent service: run one Flow Pulse check. No planning.")
    public record PulseRequest(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "pulse-1") String runId,
            @Schema(description = "Product.", example = "1") long productId,
            @Schema(description = "Environment id.", example = "3") long environmentId,
            @Schema(description = "Environment name.", example = "production") String environment,
            @Schema(description = "Window.") Window window,
            @Schema(description = "Business hours.") BusinessHours businessHours,
            @Schema(description = "Workflows to check.") List<PulseWorkflow> workflows,
            @Schema(description = "Dashboards to read.") List<PulseDashboard> dashboards,
            @Schema(description = "Connectors without secrets.") List<Connector> connectors,
            @Schema(description = "Limits.") Limits limits,
            @Schema(description = "Model for the headline; without one no summary.", example = "claude-haiku-5-5")
            String summaryModel) {
    }

    @Schema(description = "Result of one workflow step: messages counted and failures counted.")
    public record PulseStepResult(
            @Schema(description = "Workflow id.", example = "1") long workflowId,
            @Schema(description = "Step id.", example = "w1s1") String stepId,
            @Schema(description = "ok, failed, unknown or skipped.", example = "ok") String status,
            @Schema(description = "Success messages counted.", example = "986") long messages,
            @Schema(description = "Failures counted.", example = "212") long failures,
            @Schema(description = "Why the step could not be checked.") CheckError checkError) {
    }

    @Schema(description = "One dashboard panel's value and verdict.")
    public record PulsePanel(
            @Schema(description = "Panel name.", example = "lag orders.created") String name,
            @Schema(description = "Value.", example = "4200") Double value,
            @Schema(description = "Unit.", example = "messages") String unit,
            @Schema(description = "ok, amber, red or none.", example = "amber") String verdict,
            @Schema(description = "Where the verdict came from: panel_threshold, monitor, problem or none.",
                    example = "panel_threshold") String verdictSource) {
    }

    @Schema(description = "Result of reading one dashboard.")
    public record PulseDashboardResult(
            @Schema(description = "System.", example = "4") Long systemId,
            @Schema(description = "The dashboard.") DashboardRef dashboard,
            @Schema(description = "ok, amber, red, none or unreadable.", example = "amber") String verdict,
            @Schema(description = "Panels read.") List<PulsePanel> panels,
            @Schema(description = "Why it could not be read.") CheckError checkError) {
    }

    @Schema(description = "Agent service to Java API: the result of a Flow Pulse check.")
    public record PulseResult(
            @Schema(description = "Contract version.", example = "flowark/v1") String version,
            @Schema(description = "Run id.", example = "pulse-1") String runId,
            @Schema(description = "Window checked.") Window window,
            @Schema(description = "Per workflow step.") List<PulseStepResult> steps,
            @Schema(description = "Per dashboard.") List<PulseDashboardResult> dashboards,
            @Schema(description = "Tools skipped because of an open circuit breaker or no read access.")
            List<String> toolsSkipped,
            @Schema(description = "Headline summary, when a model was given.", example = "Payments flowing.")
            String headline,
            @Schema(description = "Usage of the run.") Usage usage) {
    }
}
