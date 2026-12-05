package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Connection;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.model.WorkflowSystem;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.service.ContextResolver.RegionChoice;
import com.flowark.api.service.ContextResolver.Resolved;
import com.flowark.api.service.ContextResolver.Scope;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.LogText;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.linking.BuildRequest;
import com.flowark.linking.Built;
import com.flowark.linking.Identifier;
import com.flowark.linking.LinkBuilder;
import com.flowark.linking.ResolvedField;
import com.flowark.model.context.ContextField;
import com.flowark.model.context.ContextPreview;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.InvestigationResultMode;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.MissingReason;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.investigation.AggregatedLink;
import com.flowark.model.investigation.DashboardHit;
import com.flowark.model.investigation.HealthRow;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.investigation.MissingLink;
import com.flowark.model.investigation.SystemLink;
import com.flowark.model.investigation.SystemRow;
import com.flowark.model.investigation.WorkflowLink;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Links-only investigation: builds deep links and health tables, never queries the tools themselves. */
@Slf4j
@Service
@Transactional(readOnly = true)
public class InvestigationService {

    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };

    private final ProductService products;
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;
    private final WorkflowRepository workflows;
    private final SystemRepository systems;
    private final ToolCatalog tools;
    private final ContextResolver resolver;
    private final AttributeSupport attributes;
    private final LinkBuilder builder;
    private final DtoMapper mapper;
    private final JsonSupport json;
    private final MeterRegistry meters;

    public InvestigationService(ProductService products, EnvironmentCatalog environments, PlatformCatalog platforms,
                                WorkflowRepository workflows, SystemRepository systems, ToolCatalog tools,
                                ContextResolver resolver, AttributeSupport attributes, LinkBuilder builder,
                                DtoMapper mapper, JsonSupport json, MeterRegistry meters) {
        this.products = products;
        this.environments = environments;
        this.platforms = platforms;
        this.workflows = workflows;
        this.systems = systems;
        this.tools = tools;
        this.resolver = resolver;
        this.attributes = attributes;
        this.builder = builder;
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
        Identifier id = identifier == null ? null : new Identifier(request.identifierRole(), identifier);
        Context ctx = new Context(product, env, id, from, to, request.region(), excluded(request.excludeFields()),
                platformsById(productId), toolsById(productId), workflow, single != null,
                Boolean.TRUE.equals(request.errorsOnly()), Boolean.TRUE.equals(request.showUndeployed()),
                Boolean.TRUE.equals(request.searchAnywhere()), traceIdentifier(request.correlationId()));
        log.debug("investigation for product {} runs in mode {}: environment {}, workflow {}, system {}, {} system(s) in "
                + "scope, window {} to {}", productId, mode, env.getId(), workflow == null ? null : workflow.getId(),
                single == null ? null : single.getId(), scope.size(), from, to);
        InvestigationResult result = switch (mode) {
            case A, C -> perSystem(ctx, scope, mode);
            case B -> identifierOnly(ctx, productId);
        };
        log.debug("investigation for product {} in mode {} built {} link(s), {} missing, {} health row(s)", productId,
                mode, result.links().size() + (result.aggregatedLink() == null ? 0 : 1), result.missingLinks().size(),
                result.healthRows() == null ? 0 : result.healthRows().size());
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
                platformsById(productId), toolsById(productId), workflow, true, false, false, false, null);
        Platform platform = ctx.platforms().get(system.getPlatformId());
        if (platform == null || !resolver.deployed(system, platform, env)) {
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
            List<ContextField> fields = withUse(resolved.fields(), usedBy(ctx, tool, system, resolved, choice.region()));
            out.add(new ContextPreview(system.getId(), system.getName(), tool.getId(), tool.getName(),
                    tool.getCategory(), env.getId(), env.getName(), choice.region(), fields,
                    filtersText(ctx, tool, system, resolved, choice.region()), resolved.warnings()));
        }
        return out;
    }

    /** The correlation id the agent resolved, as the identifier trace links search; null when there is none. */
    private static Identifier traceIdentifier(String correlationId) {
        String value = correlationId == null ? "" : correlationId.strip();
        return value.isEmpty() ? null : new Identifier(AttributeRole.CORRELATION_ID, value);
    }

    private record Context(Product product, Environment env, Identifier identifier, Instant from, Instant to,
                           String requestedRegion, Set<String> excluded, Map<Long, Platform> platforms,
                           Map<Long, Tool> tools, Workflow workflow, boolean singleSystem, boolean errorsOnly,
                           boolean showUndeployed, boolean searchAnywhere, Identifier traceIdentifier) {
        /** What a link of this kind searches: trace links use the correlation id the agent resolved, when there is one. */
        Identifier identifierFor(LinkKind kind) {
            return kind == LinkKind.TRACE && traceIdentifier != null ? traceIdentifier : identifier;
        }

        String identifierValue() {
            return identifier == null ? null : identifier.value();
        }
    }

    /** What one tool entry brings to a workflow-wide link: the fields and services of the systems it covers. */
    private static final class ToolWide {
        private final Tool tool;
        private final String address;
        private final List<List<ResolvedField>> groups = new ArrayList<>();
        private final Set<String> services = new LinkedHashSet<>();
        private final Set<Long> systemIds = new LinkedHashSet<>();

        private ToolWide(Tool tool, String address) {
            this.tool = tool;
            this.address = address;
        }
    }

    private Map<Long, Platform> platformsById(Long productId) {
        Map<Long, Platform> out = new LinkedHashMap<>();
        platforms.list(productId).forEach(p -> out.put(p.getId(), p));
        return out;
    }

    private Map<Long, Tool> toolsById(Long productId) {
        Map<Long, Tool> out = new LinkedHashMap<>();
        tools.list(productId).forEach(t -> out.put(t.getId(), t));
        return out;
    }

    private static Set<String> excluded(List<String> names) {
        Set<String> out = new HashSet<>();
        if (names != null) {
            names.forEach(n -> out.add(n.trim().toLowerCase(Locale.ROOT)));
        }
        return out;
    }

    /** The link kinds a tool entry produces: its own choice, else a search for tools with a pattern, else its category. */
    public List<LinkKind> kindsOf(Tool tool) {
        List<LinkKind> own = mapper.links(tool.getLinks());
        if (!own.isEmpty()) {
            return own;
        }
        if (tool.getSearchUrlTemplate() != null && !tool.getSearchUrlTemplate().isBlank()) {
            return List.of(LinkKind.LOG_SEARCH);
        }
        return switch (tool.getCategory()) {
            case LOGGING -> List.of(LinkKind.LOG_SEARCH);
            case APM -> List.of(LinkKind.SERVICE, LinkKind.PROBLEMS);
            case TRACING -> List.of(LinkKind.TRACE);
            default -> List.of();
        };
    }

    // ------------------------------------------------------------------ modes A and C: per system

    private InvestigationResult perSystem(Context ctx, List<SystemEntity> scope, InvestigationResultMode mode) {
        List<SystemLink> links = new ArrayList<>();
        List<MissingLink> missing = new ArrayList<>();
        List<SystemRow> rows = new ArrayList<>();
        Map<Long, ToolWide> wide = new LinkedHashMap<>();
        for (SystemEntity system : scope) {
            rows.add(systemRow(ctx, system, links, missing, wide));
        }
        String regionUsed = links.stream().map(SystemLink::region).filter(r -> r != null).findFirst().orElse(null);
        List<WorkflowLink> workflowLinks = new ArrayList<>();
        if (ctx.workflow() != null && !ctx.singleSystem()) {
            workflowLinks.addAll(workflowWide(ctx, wide));
        }
        List<HealthRow> health = mode == InvestigationResultMode.C ? healthRows(ctx, scope) : List.of();
        InvestigationResult base = result(ctx, mode, regionUsed == null ? ctx.requestedRegion() : regionUsed, links, null,
                health, dashboards(ctx, scope), missing);
        return withParts(base, rows, workflowLinks);
    }

    private SystemRow systemRow(Context ctx, SystemEntity system, List<SystemLink> links, List<MissingLink> missing,
                                Map<Long, ToolWide> wide) {
        Platform platform = ctx.platforms().get(system.getPlatformId());
        boolean external = "external".equals(String.valueOf(mapper.metadata(system.getMetadata()).get("boundary")));
        List<String> warnings = new ArrayList<>();
        if (platform == null) {
            missing.add(missing(system, "System has no platform", MissingReason.NO_TOOL, null, null));
            return row(ctx, system, null, false, external, List.of(), warnings);
        }
        boolean deployed = resolver.deployed(system, platform, ctx.env());
        if (!deployed) {
            String reason = "System does not run in environment " + ctx.env().getName();
            missing.add(missing(system, reason, MissingReason.NOT_DEPLOYED, null, null));
            warnings.add("Not deployed in " + ctx.env().getName());
            if (!ctx.showUndeployed()) {
                return row(ctx, system, platform, false, external, List.of(), warnings);
            }
        }
        RegionChoice choice;
        try {
            choice = resolver.region(ctx.env(), platform, ctx.requestedRegion());
        } catch (BadRequestException e) {
            missing.add(missing(system, e.getMessage(), null, null, null));
            return row(ctx, system, platform, deployed, external, List.of(), warnings);
        }
        List<Tool> covering = resolver.coveringToolIds(ctx.product(), system, platform).stream()
                .map(id -> ctx.tools().get(id)).filter(t -> t != null).toList();
        if (covering.isEmpty()) {
            missing.add(missing(system, "No tool configured for this system",
                    external ? MissingReason.EXTERNAL_SYSTEM : MissingReason.NO_TOOL, null, null));
        }
        boolean hasLogs = false;
        for (Tool tool : covering) {
            hasLogs |= linksOfTool(ctx, system, platform, tool, choice, links, missing, wide);
        }
        List<Long> callers = List.of();
        if (!hasLogs && ctx.workflow() != null && !external && !"application".equals(system.getType())) {
            callers = callersOf(ctx, system);
            if (!callers.isEmpty()) {
                missing.add(missing(system, "No own logs: see " + callers.size() + " calling system(s)",
                        MissingReason.LOGS_FROM_CALLER, LinkKind.LOG_SEARCH, null));
            }
        }
        return row(ctx, system, platform, deployed, external, callers, warnings);
    }

    private SystemRow row(Context ctx, SystemEntity system, Platform platform, boolean deployed, boolean external,
                          List<Long> logsFrom, List<String> warnings) {
        List<String> deployedIn = new ArrayList<>();
        if (platform != null) {
            environments.list(ctx.product().getId()).forEach(e -> {
                if (resolver.deployed(system, platform, e)) {
                    deployedIn.add(e.getName());
                }
            });
        }
        return new SystemRow(system.getId(), system.getName(), system.getType(),
                platform == null ? null : platform.getName(), deployed, deployedIn, external, logsFrom, warnings);
    }

    /** Calling systems of the workflow's connections that are active in the environment. */
    private List<Long> callersOf(Context ctx, SystemEntity system) {
        Set<Long> out = new LinkedHashSet<>();
        for (Connection c : ctx.workflow().getConnections()) {
            if (c.getToSystem().getId().equals(system.getId()) && connectionActive(ctx, c)) {
                out.add(c.getFromSystem().getId());
            }
        }
        return new ArrayList<>(out);
    }

    /** A call is active in an environment when its own list allows it and both of its systems are deployed there. */
    boolean connectionActive(Context ctx, Connection c) {
        List<Long> own = mapper.ids(c.getEnvironments());
        if (!own.isEmpty() && !own.contains(ctx.env().getId())) {
            return false;
        }
        return endDeployed(ctx, c.getFromSystem()) && endDeployed(ctx, c.getToSystem());
    }

    private boolean endDeployed(Context ctx, SystemEntity system) {
        Platform platform = ctx.platforms().get(system.getPlatformId());
        return platform == null || resolver.deployed(system, platform, ctx.env());
    }

    /** Builds every link of one tool entry for one system; returns true when a log search was produced. */
    private boolean linksOfTool(Context ctx, SystemEntity system, Platform platform, Tool tool, RegionChoice choice,
                                List<SystemLink> links, List<MissingLink> missing, Map<Long, ToolWide> wide) {
        List<LinkKind> kinds = kindsOf(tool);
        if (kinds.isEmpty()) {
            return false;
        }
        Optional<String> address = baseUrl(tool, ctx.env());
        if (address.isEmpty()) {
            missing.add(missing(system, "Tool " + tool.getName() + " has no base URL for environment "
                    + ctx.env().getName(), MissingReason.NO_ADDRESS_IN_ENVIRONMENT, null, tool.getName()));
            return false;
        }
        Resolved resolved = resolver.resolve(tool, new Scope(ctx.product(), ctx.env(), platform, system, ctx.workflow()),
                choice.region(), choice.warnings());
        List<ResolvedField> fields = fieldsOf(resolved);
        boolean logs = false;
        for (LinkKind kind : kinds) {
            Built built = builder.build(request(ctx, tool, kind, address.get(), fields, system.getName(), choice.region())
                    .build());
            if (built.isMissing()) {
                missing.add(missing(system, "Tool " + tool.getName() + ": " + built.detail(), built.missing(), kind,
                        tool.getName()));
                continue;
            }
            logs |= kind == LinkKind.LOG_SEARCH;
            links.add(link(system, tool, kind, address.get(), choice.region(), built, resolved));
        }
        if (kinds.contains(LinkKind.LOG_SEARCH) || kinds.contains(LinkKind.PROBLEMS) || kinds.contains(LinkKind.TRACE)) {
            ToolWide entry = wide.computeIfAbsent(tool.getId(), k -> new ToolWide(tool, address.get()));
            entry.groups.add(fields);
            entry.systemIds.add(system.getId());
            fields.stream().filter(f -> f.role() == AttributeRole.SERVICE).forEach(f -> entry.services.add(f.value()));
        }
        return logs;
    }

    private SystemLink link(SystemEntity system, Tool tool, LinkKind kind, String address, String region, Built built,
                            Resolved resolved) {
        List<ContextField> context = withUse(resolved.fields(), built.used());
        return new SystemLink(system.getId(), system.getName(), system.getType(), tool.getName(), tool.getCategory(), region,
                built.url(), address, built.filters(), context, built.unresolved(), withBuilt(resolved.warnings(), built), kind,
                built.query());
    }

    private BuildRequest.Builder request(Context ctx, Tool tool, LinkKind kind, String address, List<ResolvedField> fields,
                                         String systemName, String region) {
        Map<String, String> variables = json.read(tool.getVariables(), STRING_MAP);
        return BuildRequest.builder(kind).vendor(tool.getVendor())
                .toolPattern(kind == LinkKind.LOG_SEARCH ? tool.getSearchUrlTemplate() : null).address(address)
                .fields(fields).identifier(ctx.identifierFor(kind)).errorsOnly(ctx.errorsOnly()).window(ctx.from(), ctx.to())
                .searchAnywhere(ctx.searchAnywhere()).region(region).environment(ctx.env().getName())
                .systemName(systemName).variables(variables)
                .excluded(ctx.excluded());
    }

    private static List<ResolvedField> fieldsOf(Resolved resolved) {
        return resolved.fields().stream().map(f -> new ResolvedField(f.fieldName(), f.value(), f.role(), f.source(),
                f.owner())).toList();
    }

    /** Marks which fields went into the query. */
    private static List<ContextField> withUse(List<ContextField> fields, List<ResolvedField> used) {
        return fields.stream().map(f -> new ContextField(f.fieldName(), f.value(), f.type(), f.source(), f.region(),
                used.stream().anyMatch(u -> u.name().equals(f.fieldName()) && u.value().equals(f.value())), f.role(),
                f.owner())).toList();
    }

    private List<ResolvedField> usedBy(Context ctx, Tool tool, SystemEntity system, Resolved resolved, String region) {
        List<LinkKind> kinds = kindsOf(tool);
        Optional<String> address = baseUrl(tool, ctx.env());
        if (!kinds.contains(LinkKind.LOG_SEARCH) || address.isEmpty()) {
            return List.of();
        }
        return builder.build(request(ctx, tool, LinkKind.LOG_SEARCH, address.get(), fieldsOf(resolved), system.getName(),
                region).build()).used();
    }

    private String filtersText(Context ctx, Tool tool, SystemEntity system, Resolved resolved, String region) {
        Optional<String> address = baseUrl(tool, ctx.env());
        if (!kindsOf(tool).contains(LinkKind.LOG_SEARCH) || address.isEmpty()) {
            return null;
        }
        return builder.build(request(ctx, tool, LinkKind.LOG_SEARCH, address.get(), fieldsOf(resolved), system.getName(),
                region).build()).filters();
    }

    // ------------------------------------------------------------------ workflow-wide links

    private List<WorkflowLink> workflowWide(Context ctx, Map<Long, ToolWide> wide) {
        List<WorkflowLink> out = new ArrayList<>();
        for (ToolWide entry : wide.values()) {
            List<LinkKind> kinds = kindsOf(entry.tool);
            if (kinds.contains(LinkKind.LOG_SEARCH) && !entry.groups.isEmpty()) {
                Built built = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor(entry.tool.getVendor())
                        .toolPattern(entry.tool.getSearchUrlTemplate()).address(entry.address).groups(entry.groups)
                        .services(List.copyOf(entry.services)).identifier(ctx.identifier()).errorsOnly(ctx.errorsOnly())
                        .searchAnywhere(ctx.searchAnywhere()).window(ctx.from(), ctx.to()).region(ctx.requestedRegion())
                        .environment(ctx.env().getName())
                        .variables(json.read(entry.tool.getVariables(), STRING_MAP)).excluded(ctx.excluded()).build());
                out.add(workflowLink(entry.tool, LinkKind.LOG_SEARCH, entry.address, built, entry.systemIds, List.of()));
            }
            if (kinds.contains(LinkKind.PROBLEMS)) {
                Built built = builder.build(BuildRequest.builder(LinkKind.PROBLEMS).vendor(entry.tool.getVendor())
                        .address(entry.address).services(List.copyOf(entry.services)).window(ctx.from(), ctx.to())
                        .environment(ctx.env().getName()).variables(json.read(entry.tool.getVariables(), STRING_MAP))
                        .excluded(ctx.excluded()).build());
                out.add(workflowLink(entry.tool, LinkKind.PROBLEMS, entry.address, built, entry.systemIds,
                        List.copyOf(entry.services)));
            }
        }
        for (Tool tool : ctx.tools().values()) {
            if (kindsOf(tool).contains(LinkKind.TRACE)) {
                Optional<String> address = baseUrl(tool, ctx.env());
                RegionChoice choice = resolver.region(ctx.env(), null, ctx.requestedRegion());
                Resolved resolved = resolver.resolve(tool, new Scope(ctx.product(), ctx.env(), null, null, ctx.workflow()),
                        choice.region(), choice.warnings());
                ToolWide covered = wide.get(tool.getId());
                List<String> services = covered == null ? List.of() : List.copyOf(covered.services);
                Built built = builder.build(BuildRequest.builder(LinkKind.TRACE).vendor(tool.getVendor())
                        .address(address.orElse(null)).fields(fieldsOf(resolved)).services(services)
                        .identifier(ctx.identifierFor(LinkKind.TRACE))
                        .window(ctx.from(), ctx.to()).region(ctx.requestedRegion()).environment(ctx.env().getName())
                        .variables(json.read(tool.getVariables(), STRING_MAP)).excluded(ctx.excluded()).build());
                out.add(workflowLink(tool, LinkKind.TRACE, address.orElse(null), built, Set.of(), List.of()));
            }
        }
        return out;
    }

    private static WorkflowLink workflowLink(Tool tool, LinkKind kind, String address, Built built, Set<Long> systemIds,
                                             List<String> services) {
        return new WorkflowLink(kind, tool.getName(), tool.getCategory(), built.url(), address, built.query(),
                new ArrayList<>(systemIds), services, withBuilt(built.unresolved(), built), built.missing(), built.detail());
    }

    /** The warnings of the context plus what the link builder said about this link (for example free text search). */
    private static List<String> withBuilt(List<String> warnings, Built built) {
        if (built.warnings() == null || built.warnings().isEmpty()) {
            return warnings;
        }
        List<String> all = new ArrayList<>(warnings == null ? List.of() : warnings);
        built.warnings().stream().filter(w -> !all.contains(w)).forEach(all::add);
        return all;
    }

    // ------------------------------------------------------------------ mode B: identifier only

    private InvestigationResult identifierOnly(Context ctx, Long productId) {
        List<Tool> searchTools = new ArrayList<>();
        List<Tool> traceTools = new ArrayList<>();
        for (Tool tool : ctx.tools().values()) {
            if (baseUrl(tool, ctx.env()).isEmpty()) {
                continue;
            }
            List<LinkKind> kinds = kindsOf(tool);
            if (kinds.contains(LinkKind.LOG_SEARCH)) {
                searchTools.add(tool);
            }
            if (kinds.contains(LinkKind.TRACE)) {
                traceTools.add(tool);
            }
        }
        if (searchTools.isEmpty() && traceTools.isEmpty()) {
            throw new BadRequestException("No tool is configured for environment " + ctx.env().getName());
        }
        Tool chosen = searchTools.stream().filter(t -> t.getId().equals(ctx.product().getDefaultToolId())).findFirst()
                .orElse(searchTools.isEmpty() ? null : searchTools.get(0));
        RegionChoice choice = resolver.region(ctx.env(), null, ctx.requestedRegion());
        List<SystemEntity> all = systems.findByProductId(productId);
        AggregatedLink aggregated = null;
        List<WorkflowLink> extra = new ArrayList<>();
        for (Tool tool : searchTools) {
            Resolved resolved = resolver.resolve(tool, new Scope(ctx.product(), ctx.env(), null, null, null),
                    choice.region(), choice.warnings());
            List<ResolvedField> fields = new ArrayList<>(fieldsOf(resolved));
            fields.addAll(indexesOfSystems(ctx, tool, all, fields));
            String address = baseUrl(tool, ctx.env()).orElseThrow();
            Built built = builder.build(request(ctx, tool, LinkKind.LOG_SEARCH, address, fields, null, choice.region()).build());
            if (built.isMissing()) {
                extra.add(workflowLink(tool, LinkKind.LOG_SEARCH, address, built, Set.of(), List.of()));
            } else if (tool == chosen) {
                aggregated = new AggregatedLink(tool.getName(), tool.getCategory(), choice.region(), built.url(), address,
                        built.filters(), withUse(resolved.fields(), built.used()), built.unresolved(),
                        withBuilt(resolved.warnings(), built), built.query());
            } else {
                extra.add(workflowLink(tool, LinkKind.LOG_SEARCH, address, built, Set.of(), List.of()));
            }
        }
        for (Tool tool : traceTools) {
            String address = baseUrl(tool, ctx.env()).orElseThrow();
            Resolved resolved = resolver.resolve(tool, new Scope(ctx.product(), ctx.env(), null, null, null),
                    choice.region(), choice.warnings());
            Built built = builder.build(BuildRequest.builder(LinkKind.TRACE).vendor(tool.getVendor()).address(address)
                    .fields(fieldsOf(resolved)).identifier(ctx.identifierFor(LinkKind.TRACE)).window(ctx.from(), ctx.to())
                    .region(choice.region())
                    .environment(ctx.env().getName()).variables(json.read(tool.getVariables(), STRING_MAP))
                    .excluded(ctx.excluded()).build());
            extra.add(workflowLink(tool, LinkKind.TRACE, address, built, Set.of(), List.of()));
        }
        InvestigationResult base = result(ctx, InvestigationResultMode.B, choice.region(), List.of(), aggregated, List.of(),
                List.of(), List.of());
        return withParts(base, List.of(), extra);
    }

    /** Where-to-search values (indexes) kept on platforms or systems are searched together when no system is chosen. */
    private List<ResolvedField> indexesOfSystems(Context ctx, Tool tool, List<SystemEntity> all, List<ResolvedField> own) {
        if (own.stream().anyMatch(f -> f.role() == AttributeRole.INDEX)) {
            return List.of();
        }
        List<ResolvedField> out = new ArrayList<>();
        for (SystemEntity system : all) {
            Platform platform = ctx.platforms().get(system.getPlatformId());
            if (platform == null || !resolver.deployed(system, platform, ctx.env())
                    || !resolver.coveringToolIds(ctx.product(), system, platform).contains(tool.getId())) {
                continue;
            }
            String region = null;
            try {
                region = resolver.region(ctx.env(), platform, ctx.requestedRegion()).region();
            } catch (BadRequestException e) {
                continue;
            }
            Resolved resolved = resolver.resolve(tool, new Scope(ctx.product(), ctx.env(), platform, system, null), region,
                    List.of());
            resolved.fields().stream().filter(f -> f.role() == AttributeRole.INDEX).forEach(f -> {
                ResolvedField field = new ResolvedField(f.fieldName(), f.value(), f.role(), f.source(), f.owner());
                if (!out.contains(field)) {
                    out.add(field);
                }
            });
        }
        return out;
    }

    // ------------------------------------------------------------------ health rows (mode C)

    private List<HealthRow> healthRows(Context ctx, List<SystemEntity> scope) {
        List<HealthRow> rows = new ArrayList<>();
        for (SystemEntity system : scope) {
            Platform platform = ctx.platforms().get(system.getPlatformId());
            boolean available = platform != null && resolver.deployed(system, platform, ctx.env());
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
        return rows;
    }

    // ------------------------------------------------------------------ dashboards

    /** Static dashboards of the investigated systems, their platforms, the workflow and the product. */
    private List<DashboardHit> dashboards(Context ctx, List<SystemEntity> scope) {
        Map<String, DashboardHit> unique = new LinkedHashMap<>();
        Set<Long> seenPlatforms = new HashSet<>();
        for (SystemEntity system : scope) {
            Platform platform = ctx.platforms().get(system.getPlatformId());
            if (platform != null && !resolver.deployed(system, platform, ctx.env()) && !ctx.showUndeployed()) {
                continue;
            }
            dashboardsOf(ctx, system, platform).forEach(h -> unique.putIfAbsent(h.url(), h));
            if (platform != null && seenPlatforms.add(platform.getId())) {
                platformDashboards(ctx, platform).stream().filter(h -> !excludedForAll(ctx, scope, h))
                        .forEach(h -> unique.putIfAbsent(h.url(), h));
            }
        }
        if (ctx.workflow() != null) {
            hits(ctx, attributes.readDashboards(ctx.workflow().getDashboards()), "workflow",
                    ctx.workflow().getName(), null, true).stream().filter(h -> !excludedForAll(ctx, scope, h))
                    .forEach(h -> unique.putIfAbsent(h.url(), h));
        }
        hits(ctx, attributes.readDashboards(ctx.product().getDashboards()), "product", ctx.product().getName(), null,
                false).forEach(h -> unique.putIfAbsent(h.url(), h));
        return new ArrayList<>(unique.values());
    }

    /** A dashboard of a tool is dropped when every investigated system excludes that tool. */
    private boolean excludedForAll(Context ctx, List<SystemEntity> scope, DashboardHit hit) {
        if (hit.toolName() == null || scope.isEmpty()) {
            return false;
        }
        Long toolId = ctx.tools().values().stream().filter(t -> t.getName().equals(hit.toolName())).map(Tool::getId)
                .findFirst().orElse(null);
        return toolId != null && scope.stream().allMatch(s -> mapper.ids(s.getExcludedToolIds()).contains(toolId));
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

    // ------------------------------------------------------------------ result helpers

    private InvestigationResult result(Context ctx, InvestigationResultMode mode, String regionUsed,
                                       List<SystemLink> links, AggregatedLink aggregated, List<HealthRow> health,
                                       List<DashboardHit> dashboards, List<MissingLink> missing) {
        Workflow workflow = ctx.workflow();
        return new InvestigationResult(mode, ctx.identifierValue(), ctx.env().getId(), ctx.env().getName(),
                workflow == null ? null : workflow.getId(), regionUsed, ctx.from(), ctx.to(), links, aggregated, health,
                dashboards, missing);
    }

    private static InvestigationResult withParts(InvestigationResult base, List<SystemRow> rows, List<WorkflowLink> wide) {
        return new InvestigationResult(base.mode(), base.identifier(), base.environmentId(), base.environmentName(),
                base.workflowId(), base.regionUsed(), base.timeFrom(), base.timeTo(), base.links(), base.aggregatedLink(),
                base.healthRows(), base.dashboards(), base.missingLinks(), rows, wide);
    }

    private static Optional<String> baseUrl(Tool tool, Environment env) {
        Optional<String> specific = tool.getEnvironments().stream()
                .filter(te -> te.getEnvironmentId().equals(env.getId())).map(ToolEnvironment::getBaseUrl).findFirst();
        return specific.isPresent() ? specific : Optional.ofNullable(tool.getBaseUrl());
    }

    private static MissingLink missing(SystemEntity system, String reason, MissingReason code, LinkKind kind,
                                       String toolName) {
        log.debug("no {} link for system {}: {} (tool {})", kind, system.getId(), code, LogText.safe(toolName));
        return new MissingLink(system.getId(), system.getName(), reason, code, kind, toolName);
    }

    /** Whether a tool category stands for logs; kept for callers that still group by category. */
    static boolean isLogging(ToolCategory category) {
        return category == ToolCategory.LOGGING;
    }
}
