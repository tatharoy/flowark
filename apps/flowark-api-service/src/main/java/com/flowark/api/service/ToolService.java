package com.flowark.api.service;

import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.domain.repository.DashboardLinkRepository;
import com.flowark.api.domain.repository.EnvironmentRepository;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.tool.ToolDto;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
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
    private final EnvironmentRepository environments;
    private final SystemRepository systems;
    private final DashboardLinkRepository dashboardLinks;
    private final JsonSupport json;
    private final DtoMapper mapper;

    public ToolService(ProductService products, ProductRepository productRepository, ToolRepository tools,
                       EnvironmentRepository environments, SystemRepository systems,
                       DashboardLinkRepository dashboardLinks, JsonSupport json, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.tools = tools;
        this.environments = environments;
        this.systems = systems;
        this.dashboardLinks = dashboardLinks;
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
            if (p.getPrimaryToolId() == null) {
                p.setPrimaryToolId(saved.getId());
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
        if (systems.existsByToolId(id) || dashboardLinks.existsByToolId(id)) {
            throw new ConflictException("Tool '" + tool.getName()
                    + "' is used by systems or dashboard links and cannot be deleted");
        }
        productRepository.findById(productId).ifPresent(p -> {
            if (id.equals(p.getPrimaryToolId())) {
                p.setPrimaryToolId(null);
            }
        });
        tools.delete(tool);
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
        tool.setVendor(request.vendor());
        tool.setIcon(TextSanitizer.clean(request.icon()));
        tool.setDefaultIdentifierField(TextSanitizer.clean(request.defaultIdentifierField()));
        tool.setDefaultLogIndex(TextSanitizer.clean(request.defaultLogIndex()));
        tool.setSearchUrlTemplate(requireTemplate(request.searchUrlTemplate()));
        tool.setVariables(request.variables() == null || request.variables().isEmpty()
                ? null : json.write(request.variables()));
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
            if (environments.findByIdAndProductId(dto.environmentId(), tool.getProductId()).isEmpty()) {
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
