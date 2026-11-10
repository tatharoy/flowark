package com.flowark.api.service;

import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ToolService {

    private final ProductService products;
    private final ProductRepository productRepository;
    private final ToolRepository tools;
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;
    private final SystemRepository systems;
    private final WorkflowRepository workflows;
    private final AttributeSupport attributes;
    private final JsonSupport json;
    private final DtoMapper mapper;

    public ToolService(ProductService products, ProductRepository productRepository, ToolRepository tools,
                       EnvironmentCatalog environments, PlatformCatalog platforms, SystemRepository systems,
                       WorkflowRepository workflows, AttributeSupport attributes, JsonSupport json, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.tools = tools;
        this.environments = environments;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
        this.attributes = attributes;
        this.json = json;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<ToolDto> list(Long productId) {
        products.require(productId);
        return tools.findByProductIdOrderByNameAsc(productId).stream().map(mapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ToolDto get(Long productId, Long id) {
        return mapper.toDto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Tool require(Long productId, Long id) {
        products.require(productId);
        return tools.findByIdAndProductId(id, productId).orElseThrow(() -> ResourceNotFoundException.of("Tool", id));
    }

    public ToolDto create(Long productId, ToolRequest request) {
        products.require(productId);
        String name = requireName(request);
        if (tools.existsByProductIdAndNameIgnoreCase(productId, name)) {
            throw new ConflictException("Tool '" + name + "' already exists");
        }
        Tool tool = new Tool();
        tool.setProductId(productId);
        apply(tool, name, request);
        Tool saved = tools.save(tool);
        productRepository.findById(productId).ifPresent(p -> {
            if (p.getDefaultToolId() == null) {
                p.setDefaultToolId(saved.getId());
            }
        });
        return mapper.toDto(saved);
    }

    public ToolDto update(Long productId, Long id, ToolRequest request) {
        Tool tool = require(productId, id);
        String name = requireName(request);
        if (tools.existsByProductIdAndNameIgnoreCaseAndIdNot(productId, name, id)) {
            throw new ConflictException("Tool '" + name + "' already exists");
        }
        apply(tool, name, request);
        return mapper.toDto(tools.save(tool));
    }

    public void delete(Long productId, Long id) {
        Tool tool = require(productId, id);
        List<String> users = usedBy(productId, id);
        if (!users.isEmpty()) {
            throw new ConflictException("Tool '" + tool.getName() + "' is used by " + String.join(", ", users)
                    + " and cannot be deleted", users);
        }
        productRepository.findById(productId).ifPresent(p -> {
            if (id.equals(p.getDefaultToolId())) {
                p.setDefaultToolId(null);
            }
        });
        tools.delete(tool);
    }

    /** Names of everything whose attributes or dashboards still point at the tool. */
    private List<String> usedBy(Long productId, Long toolId) {
        List<String> users = new ArrayList<>();
        platforms.list(productId).stream()
                .filter(p -> attributes.referencesTool(p.getAttributes(), p.getDashboards(), toolId))
                .forEach(p -> users.add("platform " + p.getName()));
        systems.findByProductId(productId).stream()
                .filter(s -> attributes.referencesTool(s.getAttributes(), s.getDashboards(), toolId))
                .forEach(s -> users.add("system " + s.getName()));
        workflows.findByProductId(productId).stream()
                .filter(w -> attributes.referencesTool(w.getAttributes(), w.getDashboards(), toolId))
                .forEach(w -> users.add("workflow " + w.getName()));
        productRepository.findById(productId).filter(p -> attributes.referencesTool(p.getAttributes(),
                p.getDashboards(), toolId)).ifPresent(p -> users.add("the product"));
        return users;
    }

    private static String requireName(ToolRequest request) {
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Tool name must not be blank");
        }
        return name;
    }

    private void apply(Tool tool, String name, ToolRequest request) {
        tool.setName(name);
        tool.setCategory(request.category());
        tool.setVendor(request.vendor().trim());
        tool.setIcon(TextSanitizer.clean(request.icon()));
        tool.setSearchUrlTemplate(requireTemplate(request.searchUrlTemplate()));
        tool.setVariables(request.variables() == null || request.variables().isEmpty()
                ? null : json.write(request.variables()));
        tool.setAttributes(attributes.store(attributes.normalize(tool.getProductId(), request.attributes(), null)));
        tool.setMetadata(mapper.writeMetadata(request.metadata()));
        tool.setBaseUrl(TextSanitizer.clean(request.baseUrl()));
        tool.setLinks(request.links() == null || request.links().isEmpty() ? null
                : json.write(request.links().stream().distinct().toList()));
        replaceEnvironments(tool, request.environments());
    }

    /** Syncs in place so unchanged (tool, environment) pairs are updated rather than deleted and re-inserted. */
    private void replaceEnvironments(Tool tool, List<ToolEnvironmentDto> requested) {
        List<ToolEnvironmentDto> wanted = requested == null ? List.of() : requested;
        Set<Long> seen = new HashSet<>();
        for (ToolEnvironmentDto dto : wanted) {
            if (!seen.add(dto.environmentId())) {
                throw new BadRequestException("Environment " + dto.environmentId() + " is listed twice");
            }
            if (environments.find(tool.getProductId(), dto.environmentId()).isEmpty()) {
                throw new BadRequestException("Environment " + dto.environmentId() + " does not belong to this product");
            }
        }
        Map<Long, ToolEnvironment> existing = new HashMap<>();
        tool.getEnvironments().forEach(te -> existing.put(te.getEnvironmentId(), te));
        tool.getEnvironments().removeIf(te -> !seen.contains(te.getEnvironmentId()));
        for (ToolEnvironmentDto dto : wanted) {
            ToolEnvironment te = existing.get(dto.environmentId());
            if (te == null) {
                te = new ToolEnvironment();
                te.setTool(tool);
                te.setEnvironmentId(dto.environmentId());
                tool.getEnvironments().add(te);
            }
            te.setBaseUrl(dto.baseUrl().trim());
        }
    }

    private static String requireTemplate(String raw) {
        String template = TextSanitizer.clean(raw);
        if (template == null) {
            return null;
        }
        boolean startsWithBase = template.startsWith("{{base_url}}");
        boolean absolute = template.startsWith("https://") || template.startsWith("http://");
        if (!startsWithBase && !absolute || template.chars().anyMatch(Character::isWhitespace)) {
            throw new BadRequestException("The search URL template must start with {{base_url}} or an http(s) URL "
                    + "and contain no spaces");
        }
        return template;
    }
}
