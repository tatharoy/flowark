package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.importing.ImportRow;
import com.flowark.api.importing.TabularReader;
import com.flowark.api.support.LogText;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportRowError;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.common.PageResponse;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.DuplicatePolicy;
import com.flowark.model.system.SystemDto;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.system.WorkflowRef;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@Transactional
public class SystemService {

    private static final Map<String, String> LEGACY_TYPES = Map.ofEntries(
            Map.entry("microservice", "application"), Map.entry("api_gateway", "application"),
            Map.entry("lambda", "application"), Map.entry("load_balancer", "application"),
            Map.entry("integration_platform", "application"), Map.entry("service_mesh", "application"),
            Map.entry("external_api", "application"), Map.entry("message_broker", "messaging"),
            Map.entry("queue", "messaging"), Map.entry("broker", "messaging"), Map.entry("cache", "other"));
    private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9_-]{0,49}");

    private final ProductService products;
    private final SystemRepository systems;
    private final PlatformCatalog platforms;
    private final EnvironmentCatalog environments;
    private final ToolCatalog tools;
    private final WorkflowRepository workflows;
    private final AttributeSupport attributes;
    private final TabularReader reader;
    private final DtoMapper mapper;
    private final Validator validator;

    public SystemService(ProductService products, SystemRepository systems, PlatformCatalog platforms,
                         EnvironmentCatalog environments, ToolCatalog tools, WorkflowRepository workflows,
                         AttributeSupport attributes, TabularReader reader, DtoMapper mapper, Validator validator) {
        this.validator = validator;
        this.products = products;
        this.systems = systems;
        this.platforms = platforms;
        this.environments = environments;
        this.tools = tools;
        this.workflows = workflows;
        this.attributes = attributes;
        this.reader = reader;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<SystemDto> search(Long productId, String q, String type, Long environmentId, Long platformId,
                                          String team, Pageable pageable) {
        products.require(productId);
        Page<SystemEntity> page = systems.findAll(spec(productId, q, type,
                platformIds(productId, environmentId, platformId), team), pageable);
        View view = view(productId);
        return Pages.of(page, view::dto);
    }

    /** Every system of the product ordered by name; used to export the product definition. */
    @Transactional(readOnly = true)
    public List<SystemDto> listAll(Long productId) {
        products.require(productId);
        View view = view(productId);
        return systems.findByProductId(productId).stream()
                .sorted(java.util.Comparator.comparing(s -> s.getName().toLowerCase(Locale.ROOT)))
                .map(view::dto).toList();
    }

    @Transactional(readOnly = true)
    public SystemDto get(Long productId, Long id) {
        return view(productId).dto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public SystemEntity require(Long productId, Long id) {
        products.require(productId);
        return systems.findByIdAndProductId(id, productId).orElseThrow(() -> ResourceNotFoundException.of("System", id));
    }

    public SystemDto create(Long productId, SystemRequest request) {
        products.require(productId);
        String name = requireName(request.name());
        if (systems.existsByProductIdAndNameIgnoreCase(productId, name)) {
            throw new ConflictException("A system named '" + name + "' already exists");
        }
        SystemEntity system = new SystemEntity();
        system.setProductId(productId);
        apply(system, name, request);
        return view(productId).dto(systems.save(system));
    }

    public SystemDto update(Long productId, Long id, SystemRequest request) {
        SystemEntity system = require(productId, id);
        String name = requireName(request.name());
        if (systems.existsByProductIdAndNameIgnoreCaseAndIdNot(productId, name, id)) {
            throw new ConflictException("A system named '" + name + "' already exists");
        }
        apply(system, name, request);
        return view(productId).dto(systems.save(system));
    }

    /** Platform and environment lookups shared by every system of one response. */
    private View view(Long productId) {
        Map<Long, Platform> byId = new LinkedHashMap<>();
        platforms.list(productId).forEach(p -> byId.put(p.getId(), p));
        List<Long> allEnvironments = environments.list(productId).stream().map(Environment::getId).toList();
        Map<Long, List<WorkflowRef>> inWorkflows = new HashMap<>();
        workflows.findByProductId(productId).stream()
                .sorted(java.util.Comparator.comparing(w -> w.getName().toLowerCase(Locale.ROOT)))
                .forEach(w -> w.getSystems().forEach(ws -> inWorkflows
                        .computeIfAbsent(ws.getSystem().getId(), k -> new ArrayList<>())
                        .add(new WorkflowRef(w.getId(), w.getName()))));
        return new View(byId, allEnvironments, inWorkflows);
    }

    private final class View {
        private final Map<Long, Platform> platformsById;
        private final List<Long> allEnvironments;

        private final Map<Long, List<WorkflowRef>> workflowsBySystem;

        private View(Map<Long, Platform> platformsById, List<Long> allEnvironments,
                     Map<Long, List<WorkflowRef>> workflowsBySystem) {
            this.platformsById = platformsById;
            this.allEnvironments = allEnvironments;
            this.workflowsBySystem = workflowsBySystem;
        }

        SystemDto dto(SystemEntity system) {
            Platform platform = platformsById.get(system.getPlatformId());
            Set<Long> own = platform == null ? Set.of() : mapper.environmentIds(platform);
            List<Long> available = own.isEmpty() ? allEnvironments
                    : allEnvironments.stream().filter(own::contains).toList();
            List<Long> limited = mapper.ids(system.getEnvironments());
            if (!limited.isEmpty()) {
                available = available.stream().filter(limited::contains).toList();
            }
            return mapper.toDto(system, platform, available, workflowsBySystem.getOrDefault(system.getId(), List.of()));
        }
    }

    /** Platform ids a filter allows, or null when neither environment nor platform filters are set. */
    private Set<Long> platformIds(Long productId, Long environmentId, Long platformId) {
        if (environmentId == null && platformId == null) {
            return null;
        }
        Set<Long> ids = new HashSet<>();
        for (Platform platform : platforms.list(productId)) {
            Set<Long> envs = mapper.environmentIds(platform);
            boolean inEnvironment = environmentId == null || envs.isEmpty() || envs.contains(environmentId);
            boolean samePlatform = platformId == null || platformId.equals(platform.getId());
            if (inEnvironment && samePlatform) {
                ids.add(platform.getId());
            }
        }
        return ids;
    }

    public void delete(Long productId, Long id) {
        SystemEntity system = require(productId, id);
        List<String> using = workflows.findBySystemId(id).stream().map(Workflow::getName).toList();
        if (!using.isEmpty()) {
            throw new ConflictException("System '" + system.getName() + "' is part of " + using.size()
                    + " workflow(s): " + String.join(", ", using) + ". Remove it from those workflows first.", using);
        }
        systems.deleteById(id);
    }

    @Transactional(readOnly = true)
    public ImportValidationSummary validateImport(Long productId, String filename, byte[] content) {
        products.require(productId);
        ImportPlan plan = plan(productId, reader.read(filename, content));
        log.debug("system import check of file {} for product {}: {} rows, {} valid, {} duplicates, {} errors",
                LogText.safe(filename), productId, plan.total(), plan.valid(), plan.duplicates().size(),
                plan.errors().size());
        return new ImportValidationSummary(plan.total(), plan.valid(), plan.duplicates().size(), plan.errors(),
                plan.duplicates());
    }

    public ImportResult importSystems(Long productId, String filename, byte[] content, DuplicatePolicy policy) {
        products.require(productId);
        ImportPlan plan = plan(productId, reader.read(filename, content));
        int imported = 0;
        int updated = 0;
        int skipped = 0;
        for (PlannedRow row : plan.rows()) {
            if (row.request() == null) {
                if (row.duplicate()) {
                    skipped++;
                }
                continue;
            }
            Optional<SystemEntity> existing = systems.findByProductIdAndNameIgnoreCase(productId, row.request().name());
            if (existing.isPresent()) {
                if (policy == DuplicatePolicy.UPDATE) {
                    apply(existing.get(), existing.get().getName(), row.request());
                    systems.save(existing.get());
                    updated++;
                } else {
                    skipped++;
                }
            } else {
                SystemEntity system = new SystemEntity();
                system.setProductId(productId);
                apply(system, row.request().name(), row.request());
                systems.save(system);
                imported++;
            }
        }
        log.debug("system import of file {} for product {} (policy {}): {} rows read, {} imported, {} updated, "
                + "{} skipped, {} rows with errors", LogText.safe(filename), productId, policy, plan.total(), imported,
                updated, skipped, plan.errors().size());
        return new ImportResult(imported, updated, skipped, plan.errors());
    }

    private record PlannedRow(int number, SystemRequest request, boolean duplicate) {
    }

    private record ImportPlan(List<PlannedRow> rows, List<ImportRowError> errors, List<String> duplicates, int total) {

        int valid() {
            return (int) rows.stream().filter(r -> r.request() != null && !r.duplicate()).count();
        }
    }

    private ImportPlan plan(Long productId, List<ImportRow> rows) {
        Map<String, Tool> toolByName = new LinkedHashMap<>();
        tools.list(productId).forEach(t -> toolByName.put(t.getName().toLowerCase(Locale.ROOT), t));
        Set<String> seen = new HashSet<>();
        List<PlannedRow> planned = new ArrayList<>();
        List<ImportRowError> errors = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        for (ImportRow row : rows) {
            List<String> problems = new ArrayList<>();
            SystemRequest request = toRequest(row, toolByName, productId, problems);
            if (!problems.isEmpty()) {
                problems.forEach(p -> errors.add(new ImportRowError(row.number(), p)));
                planned.add(new PlannedRow(row.number(), null, false));
                continue;
            }
            String key = request.name().toLowerCase(Locale.ROOT);
            boolean repeatInFile = !seen.add(key);
            boolean inInventory = systems.existsByProductIdAndNameIgnoreCase(productId, request.name());
            if (repeatInFile || inInventory) {
                duplicates.add(request.name());
            }
            planned.add(new PlannedRow(row.number(), repeatInFile ? null : request, repeatInFile || inInventory));
        }
        return new ImportPlan(planned, errors, duplicates, rows.size());
    }

    private SystemRequest toRequest(ImportRow row, Map<String, Tool> toolByName, Long productId,
                                    List<String> problems) {
        String name = TextSanitizer.clean(row.get("name"));
        if (name == null) {
            problems.add("Name is required");
        }
        String rawType = row.get("type");
        String type = parseType(rawType);
        if (type == null) {
            problems.add("Unknown or missing system type '" + (rawType == null ? "" : rawType) + "'");
        }
        String platformName = TextSanitizer.clean(row.get("platform"));
        Platform platform = platformName == null ? null : platforms.findByName(productId, platformName).orElse(null);
        if (platformName == null) {
            problems.add("A platform is required");
        } else if (platform == null) {
            problems.add("Unknown platform '" + platformName + "'");
        }
        List<AttributeEntry> entries = new ArrayList<>();
        String toolText = row.get("tool");
        if (toolText != null) {
            Tool tool = toolByName.get(toolText.trim().toLowerCase(Locale.ROOT));
            if (tool == null) {
                problems.add("Unknown tool '" + toolText + "'");
            } else {
                entries.add(new AttributeEntry(null, tool.getId(), null, List.of()));
            }
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        put(metadata, "owner", firstNonNull(row.get("owner"), row.get("team")));
        put(metadata, "language", row.get("language"));
        put(metadata, "framework", row.get("framework"));
        put(metadata, "version", row.get("version"));
        put(metadata, "repository", firstNonNull(row.get("repository"), row.get("repositoryurl")));
        put(metadata, "icon", row.get("icon"));
        put(metadata, "identifierField", row.get("identifierfield"));
        put(metadata, "logIndex", row.get("logindex"));
        if ("external".equalsIgnoreCase(row.get("boundary"))) {
            metadata.put("boundary", "external");
        }
        if (rawType != null && type != null && !rawType.trim().equalsIgnoreCase(type)) {
            metadata.put("kind", rawType.trim());
        }
        if (!problems.isEmpty()) {
            return null;
        }
        SystemRequest request = new SystemRequest(name, row.get("description"), platform.getId(), type, entries,
                List.of(), metadata);
        validator.validate(request).forEach(v -> problems.add(v.getPropertyPath() + " " + v.getMessage()));
        return problems.isEmpty() ? request : null;
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    private static void put(Map<String, Object> map, String key, String value) {
        String cleaned = TextSanitizer.clean(value);
        if (cleaned != null) {
            map.put(key, cleaned);
        }
    }

    /** Lowercases a type, mapping the older fine-grained names (microservice, message_broker...) to a category. */
    static String parseType(String text) {
        if (text == null) {
            return null;
        }
        String normalized = text.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        String mapped = LEGACY_TYPES.getOrDefault(normalized, normalized);
        return TYPE.matcher(mapped).matches() ? mapped : null;
    }

    private void apply(SystemEntity system, String name, SystemRequest request) {
        Long productId = system.getProductId();
        Platform platform = platforms.find(productId, request.platformId()).orElseThrow(
                () -> new BadRequestException("Platform " + request.platformId() + " does not belong to this product"));
        String type = parseType(request.type());
        if (type == null) {
            throw new BadRequestException("The system type must be a lowercase word such as application, database "
                    + "or messaging");
        }
        Set<String> locations = new HashSet<>();
        mapper.toDto(platform).locations().forEach(l -> locations.add(l.name()));
        List<AttributeEntry> entries = attributes.normalize(productId, request.attributes(), locations);
        List<Dashboard> dashboards = attributes.normalizeDashboards(productId, request.dashboards(), locations);
        system.setName(name);
        system.setDescription(TextSanitizer.clean(request.description()));
        system.setPlatformId(platform.getId());
        system.setType(type);
        system.setAttributes(attributes.store(entries));
        system.setDashboards(attributes.store(dashboards));
        system.setMetadata(mapper.writeMetadata(request.metadata()));
        system.setEnvironments(idsJson(checkEnvironments(productId, platform, request.environmentIds())));
        system.setExcludedToolIds(idsJson(checkTools(productId, request.excludedToolIds())));
    }

    private List<Long> checkEnvironments(Long productId, Platform platform, List<Long> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        Set<Long> productEnvironments = new HashSet<>();
        environments.list(productId).forEach(e -> productEnvironments.add(e.getId()));
        Set<Long> allowed = mapper.environmentIds(platform);
        for (Long id : requested) {
            if (!productEnvironments.contains(id)) {
                throw new BadRequestException("Environment " + id + " does not belong to this product");
            }
            if (!allowed.isEmpty() && !allowed.contains(id)) {
                throw new BadRequestException("Environment " + id + " is not one of the environments of platform '"
                        + platform.getName() + "'; a system can only narrow its platform's list");
            }
        }
        return requested.stream().distinct().toList();
    }

    private List<Long> checkTools(Long productId, List<Long> requested) {
        if (requested == null || requested.isEmpty()) {
            return List.of();
        }
        for (Long id : requested) {
            if (tools.find(productId, id).isEmpty()) {
                throw new BadRequestException("Tool " + id + " is not used by this product");
            }
        }
        return requested.stream().distinct().toList();
    }

    private static String idsJson(List<Long> ids) {
        return ids.isEmpty() ? null : ids.toString().replace(" ", "");
    }

    private static String requireName(String raw) {
        String name = TextSanitizer.clean(raw);
        if (name == null) {
            throw new BadRequestException("System name must not be blank");
        }
        return name;
    }

    private static Specification<SystemEntity> spec(Long productId, String q, String type, Set<Long> platformIds,
                                                    String team) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("productId"), productId));
            if (q != null && !q.isBlank()) {
                String escaped = q.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                predicates.add(cb.like(cb.lower(root.get("name")), "%" + escaped + "%", '\\'));
            }
            if (type != null && !type.isBlank()) {
                predicates.add(cb.equal(root.get("type"), type.trim().toLowerCase(Locale.ROOT)));
            }
            if (team != null && !team.isBlank()) {
                // the owner is a metadata key stored as compact JSON: "owner":"<team>"
                String json = team.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("\"", "\\\"");
                String escaped = json.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                predicates.add(cb.like(cb.lower(root.get("metadata")), "%\"owner\":\"" + escaped + "\"%", '\\'));
            }
            if (platformIds != null) {
                predicates.add(platformIds.isEmpty() ? cb.disjunction() : root.get("platformId").in(platformIds));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
