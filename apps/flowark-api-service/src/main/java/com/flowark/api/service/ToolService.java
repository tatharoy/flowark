package com.flowark.api.service;

import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ToolEnvironment;
import com.flowark.api.domain.model.ProductTool;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.repository.ProductToolLinkRepository;
import com.flowark.model.context.AttributeEntry;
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
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns tools. They belong to an organization; a product uses some of them (a link row that may carry the product's
 * own attribute entries). The product-scoped methods keep the product API working, see {@link EnvironmentService}.
 */
@Slf4j
@Service
@Transactional
public class ToolService {

    private final ProductService products;
    private final ProductRepository productRepository;
    private final OrganizationService organizations;
    private final ToolRepository tools;
    private final ProductToolLinkRepository links;
    private final ToolCatalog catalog;
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;
    private final SystemRepository systems;
    private final WorkflowRepository workflows;
    private final AttributeSupport attributes;
    private final JsonSupport json;
    private final DtoMapper mapper;

    public ToolService(ProductService products, ProductRepository productRepository, OrganizationService organizations,
                       ToolRepository tools, ProductToolLinkRepository links, ToolCatalog catalog,
                       EnvironmentCatalog environments, PlatformCatalog platforms, SystemRepository systems,
                       WorkflowRepository workflows, AttributeSupport attributes, JsonSupport json, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.organizations = organizations;
        this.tools = tools;
        this.links = links;
        this.catalog = catalog;
        this.environments = environments;
        this.platforms = platforms;
        this.systems = systems;
        this.workflows = workflows;
        this.attributes = attributes;
        this.json = json;
        this.mapper = mapper;
    }

    private ToolDto toDto(Tool tool) {
        return mapper.toDto(tool, catalog.productIds(tool.getId()));
    }

    // ---- organization -------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ToolDto> listInOrganization(Long organizationId) {
        organizations.require(organizationId);
        return catalog.listInOrganization(organizationId).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ToolDto getInOrganization(Long organizationId, Long id) {
        return toDto(requireInOrganization(organizationId, id));
    }

    @Transactional(readOnly = true)
    public Tool requireInOrganization(Long organizationId, Long id) {
        organizations.require(organizationId);
        return catalog.findInOrganization(organizationId, id).orElseThrow(() -> ResourceNotFoundException.of("Tool", id));
    }

    public ToolDto createInOrganization(Long organizationId, ToolRequest request) {
        organizations.require(organizationId);
        return toDto(create(organizationId, requireName(request), request));
    }

    public ToolDto updateInOrganization(Long organizationId, Long id, ToolRequest request) {
        Tool tool = requireInOrganization(organizationId, id);
        String name = requireName(request);
        if (tools.existsByOrganizationIdAndNameIgnoreCaseAndIdNot(organizationId, name, id)) {
            throw new ConflictException("Tool '" + name + "' already exists in the organization");
        }
        apply(tool, name, request);
        return toDto(tools.save(tool));
    }

    /** Refused with 409 while a product uses the tool; the message names the products. */
    public void deleteInOrganization(Long organizationId, Long id) {
        Tool tool = requireInOrganization(organizationId, id);
        List<String> using = links.findByToolId(id).stream()
                .map(l -> productRepository.findById(l.getProductId()).map(p -> p.getName()).orElse("?"))
                .sorted().toList();
        if (!using.isEmpty()) {
            throw new ConflictException("Tool '" + tool.getName() + "' is used by product(s) " + String.join(", ", using)
                    + " and cannot be deleted", using);
        }
        tools.delete(tool);
    }

    private Tool create(Long organizationId, String name, ToolRequest request) {
        if (catalog.findByNameInOrganization(organizationId, name).isPresent()) {
            throw new ConflictException("Tool '" + name + "' already exists in the organization");
        }
        Tool tool = new Tool();
        tool.setOrganizationId(organizationId);
        apply(tool, name, request);
        return tools.save(tool);
    }

    // ---- product ------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<ToolDto> list(Long productId) {
        products.require(productId);
        return catalog.list(productId).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ToolDto get(Long productId, Long id) {
        return toDto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Tool require(Long productId, Long id) {
        products.require(productId);
        return catalog.find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Tool", id));
    }

    /**
     * Creates the tool in the product's organization and starts using it. When the organization already has one with
     * that name, the product starts using that one and the other fields of the request are ignored. The first tool a
     * product uses becomes its default tool.
     */
    public ToolDto create(Long productId, ToolRequest request) {
        Long organizationId = products.organizationOf(productId);
        String name = requireName(request);
        if (catalog.findByName(productId, name).isPresent()) {
            throw new ConflictException("Tool '" + name + "' already exists");
        }
        Tool tool = catalog.findByNameInOrganization(organizationId, name)
                .orElseGet(() -> create(organizationId, name, request));
        link(productId, tool.getId());
        return toDto(tool);
    }

    /** Changes the organization's tool, so every product that uses it sees the change. */
    public ToolDto update(Long productId, Long id, ToolRequest request) {
        require(productId, id);
        return updateInOrganization(products.organizationOf(productId), id, request);
    }

    /** Stops using the tool in the product; the organization keeps it. */
    public void delete(Long productId, Long id) {
        stopUsing(productId, id);
    }

    /** Writes the product's own attribute entries (already canonical JSON) for an item the product uses. */
    public void storeOverrides(Long productId, Long id, String stored) {
        links.findByProductIdAndToolId(productId, id).ifPresent(l -> l.setAttributes(stored));
    }

    /** Starts using an organization tool, or replaces the product's own attribute entries for it. */
    public void use(Long productId, Long id, List<AttributeEntry> overrides) {
        Long organizationId = products.organizationOf(productId);
        catalog.findInOrganization(organizationId, id).orElseThrow(() -> ResourceNotFoundException.of("Tool", id));
        ProductTool link = link(productId, id);
        link.setAttributes(attributes.store(attributes.normalize(productId, overrides, null)));
    }

    /** Refused while something of the product still names the tool; clears it as the default tool. */
    public void stopUsing(Long productId, Long id) {
        Tool tool = require(productId, id);
        List<String> users = usedBy(productId, id);
        if (!users.isEmpty()) {
            log.debug("product {} cannot stop using tool {}: still referenced by {} item(s)", productId, id,
                    users.size());
            throw new ConflictException("Tool '" + tool.getName() + "' is used by " + String.join(", ", users)
                    + " and cannot be removed from the product", users);
        }
        productRepository.findById(productId).ifPresent(p -> {
            if (id.equals(p.getDefaultToolId())) {
                p.setDefaultToolId(null);
            }
        });
        links.findByProductIdAndToolId(productId, id).ifPresent(links::delete);
        log.debug("product {} stopped using tool {}", productId, id);
    }

    private ProductTool link(Long productId, Long toolId) {
        ProductTool link = links.findByProductIdAndToolId(productId, toolId).orElseGet(() -> {
            ProductTool created = new ProductTool();
            created.setProductId(productId);
            created.setToolId(toolId);
            return links.save(created);
        });
        productRepository.findById(productId).ifPresent(p -> {
            if (p.getDefaultToolId() == null) {
                p.setDefaultToolId(toolId);
            }
        });
        return link;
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
        tool.setAttributes(attributes.store(attributes.normalizeInOrganization(tool.getOrganizationId(),
                request.attributes())));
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
            if (environments.findInOrganization(tool.getOrganizationId(), dto.environmentId()).isEmpty()) {
                throw new BadRequestException("Environment " + dto.environmentId()
                        + " does not belong to the organization");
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
