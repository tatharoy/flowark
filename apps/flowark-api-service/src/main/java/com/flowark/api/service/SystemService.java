package com.flowark.api.service;

import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.Workflow;
import com.flowark.api.domain.repository.DashboardLinkRepository;
import com.flowark.api.domain.repository.EnvironmentRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.importing.ImportRow;
import com.flowark.api.importing.TabularReader;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportRowError;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.common.PageResponse;
import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.DuplicatePolicy;
import com.flowark.model.enums.SystemType;
import com.flowark.model.system.SystemDto;
import com.flowark.model.system.SystemRequest;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class SystemService {

    private final ProductService products;
    private final SystemRepository systems;
    private final EnvironmentRepository environments;
    private final ToolRepository tools;
    private final WorkflowRepository workflows;
    private final DashboardLinkRepository dashboardLinks;
    private final TabularReader reader;
    private final JsonSupport json;
    private final DtoMapper mapper;
    private final Validator validator;

    public SystemService(ProductService products, SystemRepository systems, EnvironmentRepository environments,
                         ToolRepository tools, WorkflowRepository workflows, DashboardLinkRepository dashboardLinks,
                         TabularReader reader, JsonSupport json, DtoMapper mapper, Validator validator) {
        this.validator = validator;
        this.products = products;
        this.systems = systems;
        this.environments = environments;
        this.tools = tools;
        this.workflows = workflows;
        this.dashboardLinks = dashboardLinks;
        this.reader = reader;
        this.json = json;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<SystemDto> search(Long productId, String q, SystemType type, Long environmentId,
                                          Pageable pageable) {
        products.require(productId);
        Page<SystemEntity> page = systems.findAll(spec(productId, q, type, environmentId), pageable);
        Map<Long, String> toolNames = toolNames(productId);
        return Pages.of(page, s -> mapper.toDto(s, toolNames.get(s.getToolId())));
    }

    @Transactional(readOnly = true)
    public SystemDto get(Long productId, Long id) {
        SystemEntity system = require(productId, id);
        return mapper.toDto(system, toolName(productId, system.getToolId()));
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
        SystemEntity saved = systems.save(system);
        return mapper.toDto(saved, toolName(productId, saved.getToolId()));
    }

    public SystemDto update(Long productId, Long id, SystemRequest request) {
        SystemEntity system = require(productId, id);
        String name = requireName(request.name());
        if (systems.existsByProductIdAndNameIgnoreCaseAndIdNot(productId, name, id)) {
            throw new ConflictException("A system named '" + name + "' already exists");
        }
        apply(system, name, request);
        SystemEntity saved = systems.save(system);
        return mapper.toDto(saved, toolName(productId, saved.getToolId()));
    }

    public void delete(Long productId, Long id) {
        SystemEntity system = require(productId, id);
        List<String> using = workflows.findBySystemId(id).stream().map(Workflow::getName).toList();
        if (!using.isEmpty()) {
            throw new ConflictException("System '" + system.getName() + "' is part of " + using.size()
                    + " workflow(s): " + String.join(", ", using) + ". Remove it from those workflows first.", using);
        }
        dashboardLinks.deleteBySystemId(id);
        systems.deleteById(id);
    }

    @Transactional(readOnly = true)
    public ImportValidationSummary validateImport(Long productId, String filename, byte[] content) {
        products.require(productId);
        ImportPlan plan = plan(productId, reader.read(filename, content));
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
        Map<String, Environment> envByName = environments.findByProductIdOrderBySortOrderAscNameAsc(productId).stream()
                .collect(Collectors.toMap(e -> e.getName().toLowerCase(Locale.ROOT), Function.identity()));
        Map<String, Tool> toolByName = tools.findByProductIdOrderByNameAsc(productId).stream()
                .collect(Collectors.toMap(t -> t.getName().toLowerCase(Locale.ROOT), Function.identity()));
        Set<String> seen = new HashSet<>();
        List<PlannedRow> planned = new ArrayList<>();
        List<ImportRowError> errors = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        for (ImportRow row : rows) {
            List<String> problems = new ArrayList<>();
            SystemRequest request = toRequest(row, envByName, toolByName, problems);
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

    private SystemRequest toRequest(ImportRow row, Map<String, Environment> envByName, Map<String, Tool> toolByName,
                                    List<String> problems) {
        String name = TextSanitizer.clean(row.get("name"));
        if (name == null) {
            problems.add("Name is required");
        }
        SystemType type = parseType(row.get("type"));
        if (type == null) {
            problems.add("Unknown or missing system type '" + (row.get("type") == null ? "" : row.get("type")) + "'");
        }
        Set<Long> envIds = new LinkedHashSet<>();
        String envText = row.get("environments") != null ? row.get("environments") : row.get("environment");
        if (envText == null) {
            problems.add("At least one environment is required");
        } else {
            for (String part : envText.split("[,;|]")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                Environment env = envByName.get(trimmed.toLowerCase(Locale.ROOT));
                if (env == null) {
                    problems.add("Unknown environment '" + trimmed + "'");
                } else {
                    envIds.add(env.getId());
                }
            }
        }
        Long toolId = null;
        String toolText = row.get("tool");
        if (toolText != null) {
            Tool tool = toolByName.get(toolText.trim().toLowerCase(Locale.ROOT));
            if (tool == null) {
                problems.add("Unknown tool '" + toolText + "'");
            } else {
                toolId = tool.getId();
            }
        }
        Boundary boundary = "external".equalsIgnoreCase(row.get("boundary")) ? Boundary.EXTERNAL : Boundary.INTERNAL;
        if (!problems.isEmpty()) {
            return null;
        }
        SystemRequest request = new SystemRequest(name, row.get("description"), type, row.get("framework"),
                row.get("platform"), row.get("team"), toolId, row.get("logindex"), row.get("identifierfield"),
                row.get("repositoryurl"), null, null, boundary, null, envIds);
        validator.validate(request).forEach(v -> problems.add(v.getPropertyPath() + " " + v.getMessage()));
        return problems.isEmpty() ? request : null;
    }

    static SystemType parseType(String text) {
        if (text == null) {
            return null;
        }
        String normalized = text.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_");
        if ("QUEUE".equals(normalized) || "BROKER".equals(normalized)) {
            normalized = "MESSAGE_BROKER";
        }
        for (SystemType candidate : SystemType.values()) {
            if (candidate.name().equals(normalized)) {
                return candidate;
            }
        }
        return null;
    }

    private void apply(SystemEntity system, String name, SystemRequest request) {
        system.setName(name);
        system.setDescription(TextSanitizer.clean(request.description()));
        system.setType(request.type());
        system.setFramework(TextSanitizer.clean(request.framework()));
        system.setPlatform(TextSanitizer.clean(request.platform()));
        system.setTeam(TextSanitizer.clean(request.team()));
        system.setLogIndex(TextSanitizer.clean(request.logIndex()));
        system.setIdentifierField(TextSanitizer.clean(request.identifierField()));
        system.setRepositoryUrl(TextSanitizer.clean(request.repositoryUrl()));
        system.setIcon(TextSanitizer.clean(request.icon()));
        system.setMetadata(request.metadata() == null || request.metadata().isEmpty() ? null : json.write(request.metadata()));
        Boundary boundary = request.boundary() == null ? Boundary.INTERNAL : request.boundary();
        system.setBoundary(boundary);
        system.setExternalInfo(boundary == Boundary.EXTERNAL && request.externalInfo() != null
                ? json.write(request.externalInfo()) : null);
        if (request.toolId() != null && tools.findByIdAndProductId(request.toolId(), system.getProductId()).isEmpty()) {
            throw new BadRequestException("Tool " + request.toolId() + " does not belong to this product");
        }
        system.setToolId(request.toolId());
        Set<Environment> envs = new LinkedHashSet<>();
        for (Long envId : request.environmentIds()) {
            envs.add(environments.findByIdAndProductId(envId, system.getProductId()).orElseThrow(
                    () -> new BadRequestException("Environment " + envId + " does not belong to this product")));
        }
        system.getEnvironments().clear();
        system.getEnvironments().addAll(envs);
    }

    private static String requireName(String raw) {
        String name = TextSanitizer.clean(raw);
        if (name == null) {
            throw new BadRequestException("System name must not be blank");
        }
        return name;
    }

    private String toolName(Long productId, Long toolId) {
        return toolId == null ? null : tools.findByIdAndProductId(toolId, productId).map(Tool::getName).orElse(null);
    }

    private Map<Long, String> toolNames(Long productId) {
        return tools.findByProductIdOrderByNameAsc(productId).stream()
                .collect(Collectors.toMap(Tool::getId, Tool::getName));
    }

    private static Specification<SystemEntity> spec(Long productId, String q, SystemType type, Long environmentId) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("productId"), productId));
            if (q != null && !q.isBlank()) {
                String escaped = q.trim().toLowerCase(Locale.ROOT)
                        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
                predicates.add(cb.like(cb.lower(root.get("name")), "%" + escaped + "%", '\\'));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (environmentId != null) {
                predicates.add(cb.equal(root.join("environments").get("id"), environmentId));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
