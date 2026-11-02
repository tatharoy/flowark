package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.deeplink.DeepLinkEngine;
import com.flowark.api.deeplink.LinkRenderer;
import com.flowark.api.domain.model.DashboardLink;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.model.WorkflowSystem;
import com.flowark.api.domain.repository.DashboardLinkRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.enums.InvestigationResultMode;
import com.flowark.model.investigation.AggregatedLink;
import com.flowark.model.investigation.HealthRow;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.investigation.MissingLink;
import com.flowark.model.investigation.SystemLink;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Links-only investigation: builds deep links and health tables, never queries the tools themselves. */
@Service
@Transactional(readOnly = true)
public class InvestigationService {

    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };
    private static final String DEFAULT_IDENTIFIER_FIELD = "correlationId";
    private static final String ANY_INDEX = "*";

    private final ProductService products;
    private final EnvironmentService environments;
    private final WorkflowRepository workflows;
    private final SystemRepository systems;
    private final ToolRepository tools;
    private final DashboardLinkRepository dashboardLinks;
    private final DashboardLinkService dashboardLinkService;
    private final DeepLinkEngine engine;
    private final JsonSupport json;
    private final MeterRegistry meters;

    public InvestigationService(ProductService products, EnvironmentService environments,
                                WorkflowRepository workflows, SystemRepository systems, ToolRepository tools,
                                DashboardLinkRepository dashboardLinks, DashboardLinkService dashboardLinkService,
                                DeepLinkEngine engine, JsonSupport json, MeterRegistry meters) {
        this.products = products;
        this.environments = environments;
        this.workflows = workflows;
        this.systems = systems;
        this.tools = tools;
        this.dashboardLinks = dashboardLinks;
        this.dashboardLinkService = dashboardLinkService;
        this.engine = engine;
        this.json = json;
        this.meters = meters;
    }

    public InvestigationResult investigate(Long productId, InvestigationRequest request) {
        Product product = products.require(productId);
        Environment env = environments.require(productId, request.environmentId());
        Instant to = request.timeTo() != null ? request.timeTo() : Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant from = request.timeFrom() != null ? request.timeFrom() : to.minus(Duration.ofHours(1));
        if (!from.isBefore(to)) {
            throw new BadRequestException("timeFrom must be before timeTo");
        }
        String identifier = request.identifier() == null || request.identifier().isBlank()
                ? null : request.identifier().trim();

        Workflow workflow = request.workflowId() == null ? null : workflows
                .findByIdAndProductId(request.workflowId(), productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Workflow", request.workflowId()));
        SystemEntity single = request.systemId() == null ? null : systems
                .findByIdAndProductId(request.systemId(), productId)
                .orElseThrow(() -> ResourceNotFoundException.of("System", request.systemId()));
        if (single != null && workflow != null && workflow.getSystems().stream()
                .noneMatch(ws -> ws.getSystem().getId().equals(single.getId()))) {
            throw new BadRequestException("System '" + single.getName() + "' is not part of workflow '"
                    + workflow.getName() + "'");
        }
        List<SystemEntity> scope = single != null ? List.of(single) : workflow == null ? List.of()
                : workflow.getSystems().stream().sorted(Comparator.comparingInt(WorkflowSystem::getSortOrder))
                        .map(WorkflowSystem::getSystem).toList();

        InvestigationResultMode mode = identifier == null ? InvestigationResultMode.C
                : scope.isEmpty() ? InvestigationResultMode.B : InvestigationResultMode.A;
        Context ctx = new Context(product, env, identifier, from, to);
        InvestigationResult result = switch (mode) {
            case A -> modeA(ctx, workflow, scope);
            case B -> modeB(ctx);
            case C -> modeC(ctx, workflow, scope);
        };
        meters.counter("flowark.investigations.generated", "mode", mode.name()).increment();
        meters.counter("flowark.investigations.links.total").increment(result.links().size()
                + (result.aggregatedLink() == null ? 0 : 1));
        meters.counter("flowark.investigations.links.missing").increment(result.missingLinks().size());
        return result;
    }

    private record Context(Product product, Environment env, String identifier, Instant from, Instant to) {
    }

    private InvestigationResult modeA(Context ctx, Workflow workflow, List<SystemEntity> scope) {
        List<SystemLink> links = new ArrayList<>();
        List<MissingLink> missing = new ArrayList<>();
        Map<Long, Tool> toolCache = new HashMap<>();
        for (SystemEntity system : scope) {
            if (system.getEnvironments().stream().noneMatch(e -> e.getId().equals(ctx.env().getId()))) {
                missing.add(missing(system, "System does not run in environment " + ctx.env().getName()));
                continue;
            }
            if (system.getToolId() == null) {
                missing.add(missing(system, "No tool configured for this system"));
                continue;
            }
            Tool tool = toolCache.computeIfAbsent(system.getToolId(),
                    id -> tools.findById(id).orElse(null));
            if (tool == null) {
                missing.add(missing(system, "No tool configured for this system"));
                continue;
            }
            Optional<String> baseUrl = baseUrl(tool, ctx.env());
            if (baseUrl.isEmpty()) {
                missing.add(missing(system, "Tool " + tool.getName() + " has no base URL for environment "
                        + ctx.env().getName()));
                continue;
            }
            Map<String, String> vars = variables(ctx, tool, baseUrl.get(),
                    firstNonBlank(system.getLogIndex(), tool.getDefaultLogIndex(), ANY_INDEX),
                    firstNonBlank(system.getIdentifierField(), tool.getDefaultIdentifierField(),
                            DEFAULT_IDENTIFIER_FIELD));
            vars.put("system_name", system.getName());
            Optional<LinkRenderer.Rendered> rendered = engine.render(tool.getVendor(), tool.getSearchUrlTemplate(), vars);
            if (rendered.isEmpty()) {
                missing.add(missing(system, "Tool " + tool.getName() + " has no search URL template"));
                continue;
            }
            links.add(new SystemLink(system.getId(), system.getName(), system.getType(), tool.getName(),
                    rendered.get().url(), baseUrl.get(), rendered.get().unresolved()));
        }
        return result(ctx, InvestigationResultMode.A, workflow, links, null, List.of(),
                taggedDashboards(ctx, workflow), missing);
    }

    private InvestigationResult modeB(Context ctx) {
        List<Tool> candidates = tools.findByProductIdOrderByNameAsc(ctx.product().getId());
        Tool chosen = null;
        for (Tool tool : candidates) {
            if (baseUrl(tool, ctx.env()).isPresent() && (chosen == null
                    || tool.getId().equals(ctx.product().getPrimaryToolId()))) {
                chosen = tool;
            }
        }
        if (chosen == null) {
            throw new BadRequestException("No tool is configured for environment " + ctx.env().getName());
        }
        String base = baseUrl(chosen, ctx.env()).orElseThrow();
        Map<String, String> vars = variables(ctx, chosen, base, ANY_INDEX,
                firstNonBlank(chosen.getDefaultIdentifierField(), DEFAULT_IDENTIFIER_FIELD));
        Optional<LinkRenderer.Rendered> rendered = engine.render(chosen.getVendor(), chosen.getSearchUrlTemplate(), vars);
        if (rendered.isEmpty()) {
            throw new BadRequestException("Tool " + chosen.getName() + " has no search URL template");
        }
        AggregatedLink link = new AggregatedLink(chosen.getName(), rendered.get().url(), base, rendered.get().unresolved());
        return result(ctx, InvestigationResultMode.B, null, List.of(), link, List.of(), List.of(), List.of());
    }

    private InvestigationResult modeC(Context ctx, Workflow workflow, List<SystemEntity> scope) {
        Long workflowId = workflow == null ? null : workflow.getId();
        List<HealthRow> rows = new ArrayList<>();
        Map<Long, Tool> toolCache = new HashMap<>();
        for (SystemEntity system : scope) {
            Tool tool = system.getToolId() == null ? null
                    : toolCache.computeIfAbsent(system.getToolId(), id -> tools.findById(id).orElse(null));
            String login = tool == null ? null : baseUrl(tool, ctx.env()).orElse(null);
            Optional<DashboardLink> dashboard = dashboardFor(ctx, system.getId(), workflowId);
            rows.add(new HealthRow(system.getId(), system.getName(), system.getType(), ctx.env().getName(),
                    tool == null ? null : tool.getName(), dashboard.map(DashboardLink::getUrl).orElse(null), login,
                    dashboard.isPresent()));
        }
        return result(ctx, InvestigationResultMode.C, workflow, List.of(), null, rows,
                taggedDashboards(ctx, workflow), List.of());
    }

    private Optional<DashboardLink> dashboardFor(Context ctx, Long systemId, Long workflowId) {
        List<DashboardLink> candidates = dashboardLinks
                .findByProductIdAndEnvironmentIdOrderBySortOrderAscNameAsc(ctx.product().getId(), ctx.env().getId())
                .stream().filter(l -> l.getSystemId().equals(systemId)).toList();
        return candidates.stream().filter(l -> workflowId != null && workflowId.equals(l.getWorkflowId())).findFirst()
                .or(() -> candidates.stream().findFirst());
    }

    private List<DashboardLinkDto> taggedDashboards(Context ctx, Workflow workflow) {
        if (workflow == null) {
            return List.of();
        }
        return dashboardLinkService.list(ctx.product().getId(), null, ctx.env().getId(), workflow.getId());
    }

    private InvestigationResult result(Context ctx, InvestigationResultMode mode, Workflow workflow,
                                       List<SystemLink> links, AggregatedLink aggregated, List<HealthRow> health,
                                       List<DashboardLinkDto> dashboards, List<MissingLink> missing) {
        return new InvestigationResult(mode, ctx.identifier(), ctx.env().getId(), ctx.env().getName(),
                workflow == null ? null : workflow.getId(), ctx.from(), ctx.to(), links, aggregated, health,
                dashboards, missing);
    }

    private Map<String, String> variables(Context ctx, Tool tool, String baseUrl, String index, String identifierField) {
        Map<String, String> vars = new HashMap<>();
        Map<String, String> custom = json.read(tool.getVariables(), STRING_MAP);
        if (custom != null) {
            vars.putAll(custom);
        }
        vars.put(LinkRenderer.BASE_URL, baseUrl);
        vars.put("index", index);
        vars.put("identifier_field", identifierField);
        vars.put("correlation_id", ctx.identifier());
        vars.put("time_from", ctx.from().toString());
        vars.put("time_to", ctx.to().toString());
        vars.put("time_from_epoch", String.valueOf(ctx.from().toEpochMilli()));
        vars.put("time_to_epoch", String.valueOf(ctx.to().toEpochMilli()));
        vars.put("environment", ctx.env().getName());
        return vars;
    }

    private static Optional<String> baseUrl(Tool tool, Environment env) {
        return tool.getEnvironments().stream().filter(te -> te.getEnvironmentId().equals(env.getId()))
                .map(ToolEnvironment::getBaseUrl).findFirst();
    }

    private static MissingLink missing(SystemEntity system, String reason) {
        return new MissingLink(system.getId(), system.getName(), reason);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
