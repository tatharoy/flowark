package com.flowark.api.service;

import com.flowark.api.domain.model.DashboardLink;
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
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.common.ImportResult;
import com.flowark.model.common.ImportRowError;
import com.flowark.model.common.ImportValidationSummary;
import com.flowark.model.dashboardlink.DashboardLinkDto;
import com.flowark.model.dashboardlink.DashboardLinkRequest;
import com.flowark.model.enums.DuplicatePolicy;
import com.flowark.model.validation.ValidHttpUrlValidator;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class DashboardLinkService {

    private final ProductService products;
    private final DashboardLinkRepository links;
    private final SystemRepository systems;
    private final EnvironmentRepository environments;
    private final ToolRepository tools;
    private final WorkflowRepository workflows;
    private final TabularReader reader;
    private final DtoMapper mapper;
    private final Validator validator;
    private final ValidHttpUrlValidator urlValidator = new ValidHttpUrlValidator();

    public DashboardLinkService(ProductService products, DashboardLinkRepository links, SystemRepository systems,
                                EnvironmentRepository environments, ToolRepository tools,
                                WorkflowRepository workflows, TabularReader reader, DtoMapper mapper,
                                Validator validator) {
        this.validator = validator;
        this.products = products;
        this.links = links;
        this.systems = systems;
        this.environments = environments;
        this.tools = tools;
        this.workflows = workflows;
        this.reader = reader;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<DashboardLinkDto> list(Long productId, Long systemId, Long environmentId, Long workflowId) {
        products.require(productId);
        List<DashboardLink> found = links.findAll(spec(productId, systemId, environmentId, workflowId),
                Sort.by("systemId", "environmentId", "sortOrder", "name"));
        return toDtos(productId, found);
    }

    @Transactional(readOnly = true)
    public DashboardLinkDto get(Long productId, Long id) {
        return toDtos(productId, List.of(require(productId, id))).get(0);
    }

    public DashboardLinkDto create(Long productId, DashboardLinkRequest request) {
        products.require(productId);
        DashboardLink link = new DashboardLink();
        link.setProductId(productId);
        apply(link, request);
        if (links.existsByProductIdAndSystemIdAndEnvironmentIdAndUrl(productId, link.getSystemId(),
                link.getEnvironmentId(), link.getUrl())) {
            throw new ConflictException("This dashboard link is already registered for the system and environment");
        }
        return toDtos(productId, List.of(links.save(link))).get(0);
    }

    public DashboardLinkDto update(Long productId, Long id, DashboardLinkRequest request) {
        DashboardLink link = require(productId, id);
        apply(link, request);
        return toDtos(productId, List.of(links.save(link))).get(0);
    }

    public void delete(Long productId, Long id) {
        links.delete(require(productId, id));
    }

    @Transactional(readOnly = true)
    public ImportValidationSummary validateImport(Long productId, String filename, byte[] content) {
        products.require(productId);
        Plan plan = plan(productId, reader.read(filename, content));
        return new ImportValidationSummary(plan.total(), plan.valid(), plan.duplicates().size(), plan.errors(),
                plan.duplicates());
    }

    public ImportResult importLinks(Long productId, String filename, byte[] content, DuplicatePolicy policy) {
        products.require(productId);
        Plan plan = plan(productId, reader.read(filename, content));
        int imported = 0;
        int updated = 0;
        int skipped = 0;
        for (Planned row : plan.rows()) {
            if (row.request() == null) {
                if (row.duplicate()) {
                    skipped++;
                }
                continue;
            }
            Optional<DashboardLink> existing = links.findOne(Specification.where(
                    (root, query, cb) -> cb.and(cb.equal(root.get("productId"), productId),
                            cb.equal(root.get("systemId"), row.request().systemId()),
                            cb.equal(root.get("environmentId"), row.request().environmentId()),
                            cb.equal(root.get("url"), row.request().url()))));
            if (existing.isPresent()) {
                if (policy == DuplicatePolicy.UPDATE) {
                    apply(existing.get(), row.request());
                    links.save(existing.get());
                    updated++;
                } else {
                    skipped++;
                }
            } else {
                DashboardLink link = new DashboardLink();
                link.setProductId(productId);
                apply(link, row.request());
                links.save(link);
                imported++;
            }
        }
        return new ImportResult(imported, updated, skipped, plan.errors());
    }

    private record Planned(DashboardLinkRequest request, boolean duplicate) {
    }

    private record Plan(List<Planned> rows, List<ImportRowError> errors, List<String> duplicates, int total) {

        int valid() {
            return (int) rows.stream().filter(r -> r.request() != null && !r.duplicate()).count();
        }
    }

    private Plan plan(Long productId, List<ImportRow> rows) {
        Map<String, SystemEntity> systemByName = systems.findByProductId(productId).stream()
                .collect(Collectors.toMap(s -> lower(s.getName()), Function.identity()));
        Map<String, Environment> envByName = environments.findByProductIdOrderBySortOrderAscNameAsc(productId).stream()
                .collect(Collectors.toMap(e -> lower(e.getName()), Function.identity()));
        Map<String, Tool> toolByName = tools.findByProductIdOrderByNameAsc(productId).stream()
                .collect(Collectors.toMap(t -> lower(t.getName()), Function.identity()));
        Map<String, Workflow> workflowByName = workflows.findAll((root, q, cb) ->
                        cb.equal(root.get("productId"), productId)).stream()
                .collect(Collectors.toMap(w -> lower(w.getName()), Function.identity()));
        List<Planned> planned = new ArrayList<>();
        List<ImportRowError> errors = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ImportRow row : rows) {
            List<String> problems = new ArrayList<>();
            DashboardLinkRequest request = toRequest(row, systemByName, envByName, toolByName, workflowByName, problems);
            if (!problems.isEmpty()) {
                problems.forEach(p -> errors.add(new ImportRowError(row.number(), p)));
                planned.add(new Planned(null, false));
                continue;
            }
            String key = request.systemId() + "|" + request.environmentId() + "|" + request.url();
            boolean repeat = !seen.add(key);
            boolean exists = links.existsByProductIdAndSystemIdAndEnvironmentIdAndUrl(productId, request.systemId(),
                    request.environmentId(), request.url());
            if (repeat || exists) {
                duplicates.add(request.name());
            }
            planned.add(new Planned(repeat ? null : request, repeat || exists));
        }
        return new Plan(planned, errors, duplicates, rows.size());
    }

    private DashboardLinkRequest toRequest(ImportRow row, Map<String, SystemEntity> systemByName,
                                           Map<String, Environment> envByName, Map<String, Tool> toolByName,
                                           Map<String, Workflow> workflowByName, List<String> problems) {
        String name = TextSanitizer.clean(row.get("name"));
        String url = row.get("url");
        if (name == null) {
            problems.add("Name is required");
        }
        if (url == null || !urlValidator.isValid(url, null)) {
            problems.add("A valid http or https URL is required");
        }
        SystemEntity system = row.get("system") == null ? null : systemByName.get(lower(row.get("system")));
        if (system == null) {
            problems.add("Unknown system '" + (row.get("system") == null ? "" : row.get("system")) + "'");
        }
        Environment env = row.get("environment") == null ? null : envByName.get(lower(row.get("environment")));
        if (env == null) {
            problems.add("Unknown environment '" + (row.get("environment") == null ? "" : row.get("environment")) + "'");
        }
        Long toolId = null;
        if (row.get("tool") != null) {
            Tool tool = toolByName.get(lower(row.get("tool")));
            if (tool == null) {
                problems.add("Unknown tool '" + row.get("tool") + "'");
            } else {
                toolId = tool.getId();
            }
        }
        Long workflowId = null;
        if (row.get("workflow") != null) {
            Workflow workflow = workflowByName.get(lower(row.get("workflow")));
            if (workflow == null) {
                problems.add("Unknown workflow '" + row.get("workflow") + "'");
            } else {
                workflowId = workflow.getId();
            }
        }
        if (system != null && env != null && system.getEnvironments().stream().noneMatch(e -> e.getId().equals(env.getId()))) {
            problems.add("System '" + system.getName() + "' does not run in environment '" + env.getName() + "'");
        }
        if (!problems.isEmpty()) {
            return null;
        }
        DashboardLinkRequest request = new DashboardLinkRequest(system.getId(), env.getId(), workflowId, toolId,
                name, url.trim(), row.get("description"), null);
        validator.validate(request).forEach(v -> problems.add(v.getPropertyPath() + " " + v.getMessage()));
        return problems.isEmpty() ? request : null;
    }

    private void apply(DashboardLink link, DashboardLinkRequest request) {
        Long productId = link.getProductId();
        SystemEntity system = systems.findByIdAndProductId(request.systemId(), productId)
                .orElseThrow(() -> new BadRequestException("System " + request.systemId() + " does not belong to this product"));
        Environment env = environments.findByIdAndProductId(request.environmentId(), productId).orElseThrow(
                () -> new BadRequestException("Environment " + request.environmentId() + " does not belong to this product"));
        if (system.getEnvironments().stream().noneMatch(e -> e.getId().equals(env.getId()))) {
            throw new BadRequestException("System '" + system.getName() + "' does not run in environment '"
                    + env.getName() + "'");
        }
        if (request.workflowId() != null && workflows.findByIdAndProductId(request.workflowId(), productId).isEmpty()) {
            throw new BadRequestException("Workflow " + request.workflowId() + " does not belong to this product");
        }
        Long toolId = request.toolId() != null ? request.toolId() : system.getToolId();
        if (toolId != null && tools.findByIdAndProductId(toolId, productId).isEmpty()) {
            throw new BadRequestException("Tool " + toolId + " does not belong to this product");
        }
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Dashboard link name must not be blank");
        }
        link.setSystemId(system.getId());
        link.setEnvironmentId(env.getId());
        link.setWorkflowId(request.workflowId());
        link.setToolId(toolId);
        link.setName(name);
        link.setUrl(request.url().trim());
        link.setDescription(TextSanitizer.clean(request.description()));
        link.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
    }

    private DashboardLink require(Long productId, Long id) {
        products.require(productId);
        return links.findByIdAndProductId(id, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dashboard link", id));
    }

    private List<DashboardLinkDto> toDtos(Long productId, List<DashboardLink> found) {
        Map<Long, String> systemNames = systems.findByProductId(productId).stream()
                .collect(Collectors.toMap(SystemEntity::getId, SystemEntity::getName));
        Map<Long, String> envNames = environments.findByProductIdOrderBySortOrderAscNameAsc(productId).stream()
                .collect(Collectors.toMap(Environment::getId, Environment::getName));
        Map<Long, String> toolNames = tools.findByProductIdOrderByNameAsc(productId).stream()
                .collect(Collectors.toMap(Tool::getId, Tool::getName));
        Map<Long, String> workflowNames = workflows.findAll((root, q, cb) -> cb.equal(root.get("productId"), productId))
                .stream().collect(Collectors.toMap(Workflow::getId, Workflow::getName));
        return found.stream().map(l -> mapper.toDto(l, systemNames.get(l.getSystemId()),
                envNames.get(l.getEnvironmentId()), workflowNames.get(l.getWorkflowId()),
                toolNames.get(l.getToolId()))).toList();
    }

    private static Specification<DashboardLink> spec(Long productId, Long systemId, Long environmentId, Long workflowId) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("productId"), productId));
            if (systemId != null) {
                predicates.add(cb.equal(root.get("systemId"), systemId));
            }
            if (environmentId != null) {
                predicates.add(cb.equal(root.get("environmentId"), environmentId));
            }
            if (workflowId != null) {
                predicates.add(cb.equal(root.get("workflowId"), workflowId));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static String lower(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }
}
