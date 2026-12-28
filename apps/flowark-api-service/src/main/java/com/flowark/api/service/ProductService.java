package com.flowark.api.service;

import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.ProductSettings;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.PromptRepository;
import com.flowark.api.domain.repository.ProductSettingsRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.ProductEnvironmentLinkRepository;
import com.flowark.api.domain.repository.ProductToolLinkRepository;
import com.flowark.api.domain.repository.WorkflowRepository;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.product.ProductDto;
import com.flowark.model.product.ProductRequest;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ProductService {

    private final ProductRepository products;
    private final EnvironmentCatalog environments;
    private final ToolCatalog tools;
    private final OrganizationService organizations;
    private final ProductEnvironmentLinkRepository environmentLinks;
    private final ProductToolLinkRepository toolLinks;
    private final SystemRepository systems;
    private final WorkflowRepository workflows;
    private final ProductSettingsRepository settings;
    private final AttributeSupport attributes;
    private final DtoMapper mapper;
    private final PromptRepository prompts;

    public ProductService(ProductRepository products, EnvironmentCatalog environments, ToolCatalog tools,
                          OrganizationService organizations, ProductEnvironmentLinkRepository environmentLinks,
                          ProductToolLinkRepository toolLinks, SystemRepository systems, WorkflowRepository workflows,
                          ProductSettingsRepository settings, AttributeSupport attributes, DtoMapper mapper,
                          PromptRepository prompts) {
        this.products = products;
        this.environments = environments;
        this.tools = tools;
        this.organizations = organizations;
        this.environmentLinks = environmentLinks;
        this.toolLinks = toolLinks;
        this.systems = systems;
        this.workflows = workflows;
        this.settings = settings;
        this.attributes = attributes;
        this.mapper = mapper;
        this.prompts = prompts;
    }

    /** Loads a product or fails with 404; every product-scoped service starts here. */
    @Transactional(readOnly = true)
    public Product require(Long productId) {
        return products.findById(productId).orElseThrow(() -> ResourceNotFoundException.of("Product", productId));
    }

    @Transactional(readOnly = true)
    public List<ProductDto> list() {
        return list(null);
    }

    /** All products, or those of one organization, by name. */
    @Transactional(readOnly = true)
    public List<ProductDto> list(Long organizationId) {
        if (organizationId != null) {
            organizations.require(organizationId);
            return products.findByOrganizationIdOrderByNameAsc(organizationId).stream().map(this::toDto).toList();
        }
        return products.findAll(Sort.by("name")).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ProductDto get(Long id) {
        return toDto(require(id));
    }

    /** The organization of a product (every product has one). */
    @Transactional(readOnly = true)
    public Long organizationOf(Long productId) {
        return require(productId).getOrganizationId();
    }

    private ProductDto toDto(Product p) {
        return mapper.toDto(p, environments.list(p.getId()).stream().map(Environment::getId).toList(),
                tools.list(p.getId()).stream().map(Tool::getId).toList());
    }

    public ProductDto create(ProductRequest request) {
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Product name must not be blank");
        }
        if (products.existsByNameIgnoreCase(name)) {
            throw new ConflictException("A product named '" + name + "' already exists");
        }
        Product product = new Product();
        product.setOrganizationId(organizations.forNewProduct(request.organizationId()).getId());
        product.setName(name);
        product.setDescription(TextSanitizer.clean(request.description()));
        if (request.investigationModeDefault() != null) {
            product.setInvestigationModeDefault(request.investigationModeDefault().value());
        }
        product.setMetadata(mapper.writeMetadata(request.metadata()));
        Product saved = products.save(product);
        ProductSettings defaults = new ProductSettings();
        defaults.setProductId(saved.getId());
        settings.save(defaults);
        return toDto(saved);
    }

    public ProductDto update(Long id, ProductRequest request) {
        Product product = require(id);
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Product name must not be blank");
        }
        if (products.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException("A product named '" + name + "' already exists");
        }
        if (request.defaultEnvironmentId() != null
                && environments.find(id, request.defaultEnvironmentId()).isEmpty()) {
            throw new BadRequestException("Default environment is not used by this product");
        }
        if (request.defaultToolId() != null && tools.find(id, request.defaultToolId()).isEmpty()) {
            throw new BadRequestException("Default tool is not used by this product");
        }
        product.setName(name);
        product.setDescription(TextSanitizer.clean(request.description()));
        product.setDefaultEnvironmentId(request.defaultEnvironmentId());
        product.setDefaultToolId(request.defaultToolId());
        if (request.investigationModeDefault() != null) {
            product.setInvestigationModeDefault(request.investigationModeDefault().value());
        }
        product.setAttributes(attributes.store(attributes.normalize(id, request.attributes(), null)));
        product.setDashboards(attributes.store(attributes.normalizeDashboards(id, request.dashboards(), null)));
        product.setMetadata(mapper.writeMetadata(request.metadata()));
        return toDto(products.save(product));
    }

    public void delete(Long id) {
        Product product = require(id);
        if (systems.existsByProductId(id) || workflows.existsByProductId(id)) {
            throw new ConflictException("Product still has systems or workflows; remove them first");
        }
        environmentLinks.deleteAll(environmentLinks.findByProductId(id));
        toolLinks.deleteAll(toolLinks.findByProductId(id));
        prompts.deleteAll(prompts.findByProductId(id));
        products.delete(product);
        products.flush();
    }
}
