package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.deeplink.DeepLinkEngine;
import com.flowark.api.deeplink.LinkRenderer;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.model.WorkflowSystem;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.service.ContextResolver.RegionChoice;
import com.flowark.api.service.ContextResolver.Resolved;
import com.flowark.api.service.ContextResolver.Scope;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.context.ContextField;
import com.flowark.model.context.ContextPreview;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.InvestigationResultMode;
import com.flowark.model.investigation.AggregatedLink;
import com.flowark.model.investigation.DashboardHit;
import com.flowark.model.investigation.HealthRow;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.investigation.MissingLink;
import com.flowark.model.investigation.SystemLink;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;
    private final WorkflowRepository workflows;
    private final SystemRepository systems;
    private final ToolRepository tools;
    private final ContextResolver resolver;
    private final AttributeSupport attributes;
    private final DeepLinkEngine engine;
    private final DtoMapper mapper;
    private final JsonSupport json;
    private final MeterRegistry meters;

    public InvestigationService(ProductService products, EnvironmentCatalog environments, PlatformCatalog platforms,
                                WorkflowRepository workflows, SystemRepository systems, ToolRepository tools,
                                ContextResolver resolver, AttributeSupport attributes, DeepLinkEngine engine,
                                DtoMapper mapper, JsonSupport json, MeterRegistry meters) {
        this.products = products;
        this.environments = environments;
        this.platforms = platforms;
        this.workflows = workflows;
        this.systems = systems;
        this.tools = tools;
        this.resolver = resolver;
        this.attributes = attributes;
        this.engine = engine;
        this.mapper = mapper;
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
        Context ctx = new Context(product, env, identifier, from, to, request.region(),
                excluded(request.excludeFields()), platformsById(productId), toolsById(productId), workflow);
        InvestigationResult result = switch (mode) {
            case A -> modeA(ctx, scope);
            case B -> modeB(ctx);
            case C -> modeC(ctx, scope);
        };
        meters.counter("flowark.investigations.generated", "mode", mode.name()).increment();
        meters.counter("flowark.investigations.links.total").increment(result.links().size()
                + (result.aggregatedLink() == null ? 0 : 1));
        meters.counter("flowark.investigations.links.missing").increment(result.missingLinks().size());
        return result;
    }

    /** Shows how links would be built for one system and environment, without running an investigation. */
    public List<ContextPreview> preview(Long productId, Long systemId, Long environmentId, String region,
                                        Long workflowId) {
        Product product = products.require(productId);
        Environment env = environments.require(productId, environmentId);
        SystemEntity system = systems.findByIdAndProductId(systemId, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("System", systemId));
        Workflow workflow = workflowId == null ? null : workflows.findByIdAndProductId(workflowId, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Workflow", workflowId));
        Context ctx = new Context(product, env, null, Instant.now(), Instant.now(), region, Set.of(),
                platformsById(productId), toolsById(productId), workflow);
        Platform platform = ctx.platforms().get(system.getPlatformId());
        if (platform == null || !resolver.available(platform, env)) {
            throw new BadRequestException("System '" + system.getName() + "' is not available in environment "
                    + env.getName());
        }
        RegionChoice choice = resolver.region(env, platform, region);
        List<ContextPreview> out = new ArrayList<>();
        for (Long toolId : resolver.coveringToolIds(product, system, platform)) {
            Tool tool = ctx.tools().get(toolId);
            if (tool == null) {
                continue;
            }
            Resolved resolved = resolver.resolve(tool, new Scope(product, env, platform, system, workflow),
                    choice.region(), choice.warnings());
            List<ContextField> fields = markUsed(resolved, ctx.excluded(), tool);
            out.add(new ContextPreview(system.getId(), system.getName(), tool.getId(), tool.getName(),
                    tool.getCategory(), env.getId(), env.getName(), choice.region(), fields,
                    filtersOf(tool, fields).display(), resolved.warnings()));
        }
        return out;
    }

    private record Context(Product product, Environment env, String identifier, Instant from, Instant to,
                           String requestedRegion, Set<String> excluded, Map<Long, Platform> platforms,
                           Map<Long, Tool> tools, Workflow workflow) {
    }

    private Map<Long, Platform> platformsById(Long productId) {
        Map<Long, Platform> out = new LinkedHashMap<>();
        platforms.list(productId).forEach(p -> out.put(p.getId(), p));
        return out;
    }

    private Map<Long, Tool> toolsById(Long productId) {
        Map<Long, Tool> out = new LinkedHashMap<>();
        tools.findByProductIdOrderByNameAsc(productId).forEach(t -> out.put(t.getId(), t));
        return out;
    }

    private static Set<String> excluded(List<String> names) {
        Set<String> out = new HashSet<>();
        if (names != null) {
            names.forEach(n -> out.add(n.trim().toLowerCase(Locale.ROOT)));
        }
        return out;
    }

    private InvestigationResult modeA(Context ctx, List<SystemEntity> scope) {
        List<SystemLink> links = new ArrayList<>();
        List<MissingLink> missing = new ArrayList<>();
        for (SystemEntity system : scope) {
            Platform platform = ctx.platforms().get(system.getPlatformId());
            if (platform == null) {
                missing.add(missing(system, "System has no platform"));
                continue;
            }
            if (!resolver.available(platform, ctx.env())) {
                missing.add(missing(system, "System does not run in environment " + ctx.env().getName()));
                continue;
            }
            RegionChoice choice;
            try {
                choice = resolver.region(ctx.env(), platform, ctx.requestedRegion());
            } catch (BadRequestException e) {
                missing.add(missing(system, e.getMessage()));
                continue;
            }
            List<Long> covering = resolver.coveringToolIds(ctx.product(), system, platform);
            if (covering.isEmpty() || covering.stream().noneMatch(id -> ctx.tools().containsKey(id))) {
                missing.add(missing(system, "No tool configured for this system"));
                continue;
            }
            for (Long toolId : covering) {
                Tool tool = ctx.tools().get(toolId);
                if (tool != null) {
                    link(ctx, system, platform, tool, choice, links, missing);
                }
            }
        }
        String regionUsed = links.stream().map(SystemLink::region).filter(r -> r != null).findFirst().orElse(null);
        return result(ctx, InvestigationResultMode.A, regionUsed, links, null, List.of(), dashboards(ctx, scope),
                missing);
    }

    private void link(Context ctx, SystemEntity system, Platform platform, Tool tool, RegionChoice choice,
                      List<SystemLink> links, List<MissingLink> missing) {
        Optional<String> baseUrl = baseUrl(tool, ctx.env());
        if (baseUrl.isEmpty()) {
            missing.add(missing(system, "Tool " + tool.getName() + " has no base URL for environment "
                    + ctx.env().getName()));
            return;
        }
        Map<String, Object> metadata = mapper.metadata(system.getMetadata());
        Resolved resolved = resolver.resolve(tool, new Scope(ctx.product(), ctx.env(), platform, system, ctx.workflow()),
                choice.region(), choice.warnings());
        List<ContextField> fields = markUsed(resolved, ctx.excluded(), tool);
        DeepLinkEngine.Filters filters = filtersOf(tool, fields);
        Map<String, String> vars = variables(ctx, tool, baseUrl.get(),
                text(metadata.get("logIndex"), ANY_INDEX), text(metadata.get("identifierField"),
                        DEFAULT_IDENTIFIER_FIELD), choice.region(), filters, fields);
        vars.put("system_name", system.getName());
        Optional<LinkRenderer.Rendered> rendered = engine.render(tool.getVendor(), tool.getSearchUrlTemplate(), vars);
        if (rendered.isEmpty()) {
            missing.add(missing(system, "Tool " + tool.getName() + " has no search URL template"));
            return;
        }
        links.add(new SystemLink(system.getId(), system.getName(), system.getType(), tool.getName(),
                tool.getCategory(), choice.region(), rendered.get().url(), baseUrl.get(), filters.display(), fields,
                rendered.get().unresolved(), resolved.warnings()));
    }

    private InvestigationResult modeB(Context ctx) {
        Tool chosen = null;
        for (Tool tool : ctx.tools().values()) {
            if (baseUrl(tool, ctx.env()).isPresent() && (chosen == null
                    || tool.getId().equals(ctx.product().getDefaultToolId()))) {
                chosen = tool;
            }
        }
        if (chosen == null) {
            throw new BadRequestException("No tool is configured for environment " + ctx.env().getName());
        }
        String base = baseUrl(chosen, ctx.env()).orElseThrow();
        RegionChoice choice = resolver.region(ctx.env(), null, ctx.requestedRegion());
        Resolved resolved = resolver.resolve(chosen, new Scope(ctx.product(), ctx.env(), null, null, null),
                choice.region(), choice.warnings());
        List<ContextField> fields = markUsed(resolved, ctx.excluded(), chosen);
        DeepLinkEngine.Filters filters = filtersOf(chosen, fields);
        Map<String, String> vars = variables(ctx, chosen, base, ANY_INDEX, DEFAULT_IDENTIFIER_FIELD, choice.region(),
                filters, fields);
        Optional<LinkRenderer.Rendered> rendered = engine.render(chosen.getVendor(), chosen.getSearchUrlTemplate(), vars);
        if (rendered.isEmpty()) {
            throw new BadRequestException("Tool " + chosen.getName() + " has no search URL template");
        }
        AggregatedLink link = new AggregatedLink(chosen.getName(), chosen.getCategory(), choice.region(),
                rendered.get().url(), base, filters.display(), fields, rendered.get().unresolved(),
                resolved.warnings());
        return result(ctx, InvestigationResultMode.B, choice.region(), List.of(), link, List.of(), List.of(),
                List.of());
    }

    private InvestigationResult modeC(Context ctx, List<SystemEntity> scope) {
        List<HealthRow> rows = new ArrayList<>();
        for (SystemEntity system : scope) {
            Platform platform = ctx.platforms().get(system.getPlatformId());
            boolean available = platform != null && resolver.available(platform, ctx.env());
            Tool tool = null;
            if (available) {
                tool = resolver.coveringToolIds(ctx.product(), system, platform).stream()
                        .map(id -> ctx.tools().get(id)).filter(t -> t != null && baseUrl(t, ctx.env()).isPresent())
                        .findFirst().orElse(null);
            }
            String login = tool == null ? null : baseUrl(tool, ctx.env()).orElse(null);
            Optional<DashboardHit> dashboard = available ? dashboardsOf(ctx, system, platform).stream().findFirst()
                    : Optional.empty();
            rows.add(new HealthRow(system.getId(), system.getName(), system.getType(), ctx.env().getName(),
                    platform == null ? null : platform.getName(), tool == null ? null : tool.getName(),
                    dashboard.map(DashboardHit::url).orElse(null), login, dashboard.isPresent()));
        }
        return result(ctx, InvestigationResultMode.C, ctx.requestedRegion(), List.of(), null, rows,
                dashboards(ctx, scope), List.of());
    }

    /** Static dashboards of the investigated systems, their platforms, the workflow and the product. */
    private List<DashboardHit> dashboards(Context ctx, List<SystemEntity> scope) {
        Map<String, DashboardHit> unique = new LinkedHashMap<>();
        Set<Long> seenPlatforms = new HashSet<>();
        for (SystemEntity system : scope) {
            Platform platform = ctx.platforms().get(system.getPlatformId());
            if (platform != null && !resolver.available(platform, ctx.env())) {
                continue;
            }
            dashboardsOf(ctx, system, platform).forEach(h -> unique.putIfAbsent(h.url(), h));
            if (platform != null && seenPlatforms.add(platform.getId())) {
                platformDashboards(ctx, platform).forEach(h -> unique.putIfAbsent(h.url(), h));
            }
        }
        if (ctx.workflow() != null) {
            hits(ctx, attributes.readDashboards(ctx.workflow().getDashboards()), "workflow",
                    ctx.workflow().getName(), null, true).forEach(h -> unique.putIfAbsent(h.url(), h));
        }
        hits(ctx, attributes.readDashboards(ctx.product().getDashboards()), "product", ctx.product().getName(), null,
                false).forEach(h -> unique.putIfAbsent(h.url(), h));
        return new ArrayList<>(unique.values());
    }

    private List<DashboardHit> dashboardsOf(Context ctx, SystemEntity system, Platform platform) {
        List<DashboardHit> own = hits(ctx, attributes.readDashboards(system.getDashboards()), "system",
                system.getName(), platform, false);
        if (!own.isEmpty() || platform == null) {
            return own;
        }
        return platformDashboards(ctx, platform);
    }

    private List<DashboardHit> platformDashboards(Context ctx, Platform platform) {
        return hits(ctx, attributes.readDashboards(platform.getDashboards()), "platform", platform.getName(),
                platform, false);
    }

    private List<DashboardHit> hits(Context ctx, List<Dashboard> dashboards, String ownerType, String ownerName,
                                    Platform platform, boolean ownedByWorkflow) {
        String region = regionOrNull(ctx, platform);
        List<DashboardHit> out = new ArrayList<>();
        for (Dashboard d : dashboards) {
            boolean environmentOk = d.environmentId() == null || d.environmentId().equals(ctx.env().getId());
            boolean regionOk = d.region() == null || d.region().equalsIgnoreCase(region);
            boolean tagOk = ownedByWorkflow || d.workflow() == null
                    || ctx.workflow() != null && d.workflow().equalsIgnoreCase(ctx.workflow().getName());
            if (environmentOk && regionOk && tagOk) {
                Tool tool = d.toolId() == null ? null : ctx.tools().get(d.toolId());
                out.add(new DashboardHit(d.name(), d.url(), tool == null ? null : tool.getName(), ownerType,
                        ownerName, d.environmentId() == null ? null : ctx.env().getName(), d.region()));
            }
        }
        return out;
    }

    private String regionOrNull(Context ctx, Platform platform) {
        try {
            return resolver.region(ctx.env(), platform, ctx.requestedRegion()).region();
        } catch (BadRequestException e) {
            return null;
        }
    }

    private InvestigationResult result(Context ctx, InvestigationResultMode mode, String regionUsed,
                                       List<SystemLink> links, AggregatedLink aggregated, List<HealthRow> health,
                                       List<DashboardHit> dashboards, List<MissingLink> missing) {
        Workflow workflow = ctx.workflow();
        return new InvestigationResult(mode, ctx.identifier(), ctx.env().getId(), ctx.env().getName(),
                workflow == null ? null : workflow.getId(), regionUsed, ctx.from(), ctx.to(), links, aggregated, health,
                dashboards, missing);
    }

    /** Marks the fields that go into the query: not excluded, and the tool's template has a filters token. */
    private List<ContextField> markUsed(Resolved resolved, Set<String> excluded, Tool tool) {
        boolean supported = engine.supportsFilters(tool.getVendor(), tool.getSearchUrlTemplate());
        return resolved.fields().stream().map(f -> new ContextField(f.fieldName(), f.value(), f.type(), f.source(),
                f.region(), supported && !excluded.contains(f.fieldName().toLowerCase(Locale.ROOT)))).toList();
    }

    private DeepLinkEngine.Filters filtersOf(Tool tool, List<ContextField> fields) {
        List<Map.Entry<String, String>> used = fields.stream().filter(ContextField::usedInQuery)
                .<Map.Entry<String, String>>map(f -> new AbstractMap.SimpleEntry<>(f.fieldName(), f.value())).toList();
        return engine.filters(tool.getVendor(), used);
    }

    private Map<String, String> variables(Context ctx, Tool tool, String baseUrl, String index, String identifierField,
                                          String region, DeepLinkEngine.Filters filters, List<ContextField> fields) {
        Map<String, String> vars = new HashMap<>();
        Map<String, String> custom = json.read(tool.getVariables(), STRING_MAP);
        if (custom != null) {
            vars.putAll(custom);
        }
        fields.forEach(f -> vars.put("attr." + f.fieldName(), f.value()));
        vars.put(LinkRenderer.BASE_URL, baseUrl);
        vars.put("index", index);
        vars.put("identifier_field", identifierField);
        if (ctx.identifier() != null) {
            vars.put("correlation_id", ctx.identifier());
        }
        vars.put("time_from", ctx.from().toString());
        vars.put("time_to", ctx.to().toString());
        vars.put("time_from_epoch", String.valueOf(ctx.from().toEpochMilli()));
        vars.put("time_to_epoch", String.valueOf(ctx.to().toEpochMilli()));
        vars.put("environment", ctx.env().getName());
        vars.put("filters", filters.token());
        if (region != null) {
            vars.put("region", region);
        }
        return vars;
    }

    private static Optional<String> baseUrl(Tool tool, Environment env) {
        return tool.getEnvironments().stream().filter(te -> te.getEnvironmentId().equals(env.getId()))
                .map(ToolEnvironment::getBaseUrl).findFirst();
    }

    private static MissingLink missing(SystemEntity system, String reason) {
        return new MissingLink(system.getId(), system.getName(), reason);
    }

    private static String text(Object value, String fallback) {
        return value == null || value.toString().isBlank() ? fallback : value.toString();
    }
}
