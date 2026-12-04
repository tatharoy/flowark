package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.support.DashboardReferences;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.agent.AgentCommon.DashboardRef;
import com.flowark.model.agent.AgentCommon.QueryRef;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AgentEnums.IdentifierRole;
import com.flowark.model.agent.FlowarkTools.ContextField;
import com.flowark.model.agent.FlowarkTools.GetConnectorsResponse;
import com.flowark.model.agent.FlowarkTools.GetQueriesRequest;
import com.flowark.model.agent.FlowarkTools.GetQueriesResponse;
import com.flowark.model.agent.FlowarkTools.GetSystemContextRequest;
import com.flowark.model.agent.FlowarkTools.GetSystemContextResponse;
import com.flowark.model.agent.FlowarkTools.GetWorkflowResponse;
import com.flowark.model.agent.FlowarkTools.ListScopeRequest;
import com.flowark.model.agent.FlowarkTools.ListScopeResponse;
import com.flowark.model.agent.FlowarkTools.MissingQuery;
import com.flowark.model.agent.FlowarkTools.ScopeEnvironment;
import com.flowark.model.agent.FlowarkTools.ScopePlatform;
import com.flowark.model.agent.FlowarkTools.ScopeSystem;
import com.flowark.model.agent.FlowarkTools.ScopeWorkflow;
import com.flowark.model.agent.FlowarkTools.SystemQueries;
import com.flowark.model.agent.FlowarkTools.WorkflowConnection;
import com.flowark.model.agent.FlowarkTools.WorkflowEntry;
import com.flowark.model.attributes.SystemAttributeView;
import com.flowark.model.context.Dashboard;
import com.flowark.model.investigation.AggregatedLink;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.investigation.SystemLink;
import com.flowark.model.system.SystemDto;
import com.flowark.model.workflow.ConnectionDto;
import com.flowark.model.workflow.LogIndicator;
import com.flowark.model.workflow.WorkflowDetailDto;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Flowark tools the agents call back (docs/design/ai-agents.md section 2). Read-only views built on the services
 * the UI uses: the agents never write vendor queries, they run the ones {@link InvestigationService} builds.
 */
@Service
@Transactional(readOnly = true)
public class AgentToolsService {

    private final SystemService systems;
    private final WorkflowService workflows;
    private final PlatformService platforms;
    private final EnvironmentCatalog environments;
    private final InvestigationService investigations;
    private final AttributesService attributes;
    private final ConnectorResolver connectors;
    private final ToolCatalog toolCatalog;

    public AgentToolsService(SystemService systems, WorkflowService workflows, PlatformService platforms,
                             EnvironmentCatalog environments, InvestigationService investigations,
                             AttributesService attributes, ConnectorResolver connectors,
                             ToolCatalog toolCatalog) {
        this.systems = systems;
        this.workflows = workflows;
        this.platforms = platforms;
        this.environments = environments;
        this.investigations = investigations;
        this.attributes = attributes;
        this.connectors = connectors;
        this.toolCatalog = toolCatalog;
    }

    public ListScopeResponse listScope(long productId, ListScopeRequest request) {
        String words = request.query() == null ? "" : request.query().trim().toLowerCase(Locale.ROOT);
        List<ScopeEnvironment> envs = environments.list(productId).stream()
                .map(e -> new ScopeEnvironment(e.getId(), e.getName())).toList();
        List<ScopePlatform> plats = platforms.list(productId).stream()
                .filter(p -> matches(words, p.name()))
                .map(p -> new ScopePlatform(p.id(), p.name(), p.type() == null ? null : p.type().toString()))
                .toList();
        List<ScopeSystem> syss = systems.listAll(productId).stream().filter(s -> matches(words, s.name()))
                .map(this::scopeSystem).toList();
        List<ScopeWorkflow> flows = workflows.listAll(productId).stream()
                .filter(w -> matches(words, w.name()) || matches(words, w.description()))
                .map(w -> new ScopeWorkflow(w.id(), w.name(), w.description(),
                        w.systems().stream().map(s -> s.systemId()).toList())).toList();
        return new ListScopeResponse(AgentEnums.VERSION, request.runId(), envs, plats, syss, flows);
    }

    public GetWorkflowResponse getWorkflow(long productId, String runId, long workflowId) {
        WorkflowDetailDto w = workflows.get(productId, workflowId);
        List<ScopeSystem> syss = w.systems().stream().map(s -> new ScopeSystem(s.systemId(), s.name(), s.type(), null,
                s.boundary() == null ? "internal" : s.boundary().value(), false, List.of())).toList();
        WorkflowEntry entry = new WorkflowEntry(w.entryPoint().systemId(),
                w.entryPoint().type() == null ? null : w.entryPoint().type().toString().toLowerCase(Locale.ROOT),
                w.entryPoint().method() == null ? null : w.entryPoint().method().toString(), w.entryPoint().endpoint());
        List<WorkflowConnection> conns = w.connections().stream().map(this::connection).toList();
        return new GetWorkflowResponse(AgentEnums.VERSION, runId, w.id(), w.name(), w.description(), entry, syss,
                conns);
    }

    public GetQueriesResponse getQueries(long productId, long environmentId, GetQueriesRequest request) {
        Instant from = request.window() == null ? null : request.window().from();
        Instant to = request.window() == null ? null : request.window().to();
        InvestigationResult result = investigations.investigate(productId, new InvestigationRequest(
                request.identifier(), request.workflowId(), request.systemId(), environmentId, request.region(), null,
                from, to, role(request.identifierRole()), request.errorsOnly(), null,
                request.identifierRole() == IdentifierRole.ANY ? Boolean.TRUE : null));
        Map<Long, List<QueryRef>> bySystem = new LinkedHashMap<>();
        Map<Long, String> names = new LinkedHashMap<>();
        for (SystemLink link : orEmpty(result.links())) {
            names.put(link.systemId(), link.systemName());
            if (isLogSearch(link) && link.query() != null && !link.query().isBlank()) {
                bySystem.computeIfAbsent(link.systemId(), k -> new ArrayList<>()).add(new QueryRef(
                        queryId(link), link.toolName(), link.query(), link.url()));
            }
        }
        List<SystemQueries> list = names.entrySet().stream().map(e -> new SystemQueries(e.getKey(), e.getValue(), false,
                bySystem.getOrDefault(e.getKey(), List.of()))).toList();
        QueryRef aggregated = aggregated(result);
        List<QueryRef> flowQueries = orEmpty(result.workflowLinks()).stream()
                .filter(l -> l.query() != null && !l.query().isBlank())
                .map(l -> new QueryRef("q-workflow-" + slug(l.toolName()) + "-" + l.kind(), l.toolName(), l.query(),
                        l.url())).toList();
        List<DashboardRef> dashboards = orEmpty(result.dashboards()).stream()
                .map(d -> new DashboardRef(d.name(), d.toolName(),
                        DashboardReferences.ref(vendorOf(productId, null, d.toolName()), d.url()), d.url())).toList();
        List<MissingQuery> missing = orEmpty(result.missingLinks()).stream()
                .map(m -> new MissingQuery(m.systemId(), m.systemName(), m.reason())).toList();
        return new GetQueriesResponse(AgentEnums.VERSION, request.runId(), result.mode().name(),
                result.environmentName(), new Window(result.timeFrom(), result.timeTo()), list, aggregated, flowQueries,
                dashboards, missing);
    }

    /** Absent keeps Flowark's default; the agent names the kind when it knows it. */
    private static AttributeRole role(IdentifierRole role) {
        if (role == null) {
            return null;
        }
        // any: searched as a correlation id in its field, plus free text (searchAnywhere), so the role stays the default
        return role == IdentifierRole.OBJECT_ID ? AttributeRole.OBJECT_ID : AttributeRole.CORRELATION_ID;
    }

    public GetSystemContextResponse getSystemContext(long productId, long environmentId,
                                                     GetSystemContextRequest request) {
        SystemDto system = systems.get(productId, request.systemId());
        SystemAttributeView view = attributes.systemView(productId, request.systemId(), environmentId,
                request.region(), null, null, null, null);
        List<ContextField> fields = view.effective().stream().map(r -> new ContextField(null, r.name(), r.role() == null
                ? null : r.role().toString().toLowerCase(Locale.ROOT), r.value(), r.layer())).toList();
        List<String> tools = view.queries().stream().map(q -> q.toolName()).distinct().toList();
        List<DashboardRef> dashboards = system.dashboards() == null ? List.of() : system.dashboards().stream()
                .map(d -> dashboard(productId, d)).toList();
        return new GetSystemContextResponse(AgentEnums.VERSION, request.runId(), system.id(), system.name(),
                system.type(), boundary(system), view.region(), tools, fields, dashboards, null);
    }

    public GetConnectorsResponse getConnectors(long productId, String runId) {
        return new GetConnectorsResponse(AgentEnums.VERSION, runId, connectors.forProduct(productId));
    }

    /** Names of the environments a product uses, for the run request. */
    public Environment environment(long productId, long environmentId) {
        return environments.find(productId, environmentId)
                .orElseThrow(() -> new BadRequestException("Environment " + environmentId + " is not used by product "
                        + productId));
    }

    /** Mode B: the one search over every system, with the query text the fields form shows (filters or url as a last resort). */
    private static QueryRef aggregated(InvestigationResult result) {
        AggregatedLink link = result.aggregatedLink();
        if (link == null) {
            return null;
        }
        String text = firstNonBlank(link.query(), link.filters(), link.url());
        return new QueryRef("q-all-" + slug(link.toolName()), link.toolName(), text, link.url());
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private ScopeSystem scopeSystem(SystemDto s) {
        return new ScopeSystem(s.id(), s.name(), s.type(), s.platformId(), boundary(s), false, List.of());
    }

    private static String boundary(SystemDto s) {
        Object value = s.metadata() == null ? null : s.metadata().get("boundary");
        return "external".equals(String.valueOf(value)) ? "external" : "internal";
    }

    private WorkflowConnection connection(ConnectionDto c) {
        List<String> success = indicators(c.logHints() == null || c.logHints().response() == null ? null
                : c.logHints().response().success());
        List<String> failure = indicators(c.logHints() == null || c.logHints().response() == null ? null
                : c.logHints().response().failure());
        com.flowark.model.workflow.LogOutcome successHints = c.logHints() == null || c.logHints().response() == null
                ? null : c.logHints().response().success();
        com.flowark.model.workflow.LogOutcome failureHints = c.logHints() == null || c.logHints().response() == null
                ? null : c.logHints().response().failure();
        return new WorkflowConnection(c.fromSystemId(), c.toSystemId(),
                c.protocol() == null ? null : c.protocol().toString().toLowerCase(Locale.ROOT),
                c.mode() == null ? null : c.mode().toString().toLowerCase(Locale.ROOT), c.label(),
                codes(c.response() == null ? null : c.response().successCodes(), successHints),
                codes(c.response() == null ? null : c.response().errorCodes(), failureHints), success, failure, null,
                c.correlationMapping() == null ? null : c.correlationMapping().downstreamField());
    }

    /** The codes of the connection's response plus the ones its log hints name, without repeats, in order. */
    private static List<Integer> codes(List<Integer> response, com.flowark.model.workflow.LogOutcome hints) {
        java.util.LinkedHashSet<Integer> all = new java.util.LinkedHashSet<>();
        if (response != null) {
            all.addAll(response);
        }
        if (hints != null && hints.statusCodes() != null) {
            all.addAll(hints.statusCodes());
        }
        return all.isEmpty() && response == null ? null : List.copyOf(all);
    }

    /**
     * Log text that tells an outcome: each indicator as {@code field=value}, and its value alone when it is a plain text
     * (not {@code *}), so a log line that only contains the text still matches.
     */
    private static List<String> indicators(com.flowark.model.workflow.LogOutcome outcome) {
        if (outcome == null || outcome.indicators() == null) {
            return List.of();
        }
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (LogIndicator i : outcome.indicators()) {
            out.add(i.field() + "=" + i.value());
            if (i.value() != null && !i.value().isBlank() && !"*".equals(i.value())) {
                out.add(i.value());
            }
        }
        return List.copyOf(out);
    }

    private DashboardRef dashboard(long productId, Dashboard d) {
        return new DashboardRef(d.name(), d.tool(), DashboardReferences.ref(vendorOf(productId, d.toolId(), d.tool()), d.url()),
                d.url());
    }

    /** The vendor of the tool a dashboard is on, which decides how its URL is read; null when the tool is not found. */
    private String vendorOf(long productId, Long toolId, String toolName) {
        if (toolId != null) {
            return toolCatalog.find(productId, toolId).map(Tool::getVendor).orElse(null);
        }
        return toolName == null ? null : toolCatalog.findByName(productId, toolName).map(Tool::getVendor).orElse(null);
    }

    /** Only log searches are run as they are in M2; the trace, service and problems links are not queries for the log agent. */
    private static boolean isLogSearch(SystemLink link) {
        return link.kind() == null || link.kind() == com.flowark.model.enums.LinkKind.LOG_SEARCH;
    }

    private static String queryId(SystemLink link) {
        return "q-" + link.systemId() + "-" + slug(link.toolName()) + (link.kind() == null ? "" : "-"
                + link.kind().toString().toLowerCase(Locale.ROOT));
    }

    private static String slug(String text) {
        return text == null ? "x" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
    }

    private static boolean matches(String words, String text) {
        return words.isEmpty() || text != null && text.toLowerCase(Locale.ROOT).contains(words);
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
