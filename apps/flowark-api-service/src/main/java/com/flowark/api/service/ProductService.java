package com.flowark.api.service;

import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.ProductSettings;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.ProductSettingsRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.domain.repository.ToolRepository;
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
    private final ToolRepository tools;
    private final SystemRepository systems;
    private final WorkflowRepository workflows;
    private final ProductSettingsRepository settings;
    private final AttributeSupport attributes;
    private final DtoMapper mapper;

    public ProductService(ProductRepository products, EnvironmentCatalog environments, ToolRepository tools,
                          SystemRepository systems, WorkflowRepository workflows,
                          ProductSettingsRepository settings, AttributeSupport attributes, DtoMapper mapper) {
        this.products = products;
        this.environments = environments;
        this.tools = tools;
        this.systems = systems;
        this.workflows = workflows;
        this.settings = settings;
        this.attributes = attributes;
        this.mapper = mapper;
    }

    /** Loads a product or fails with 404; every product-scoped service starts here. */
    @Transactional(readOnly = true)
    public Product require(Long productId) {
        return products.findById(productId).orElseThrow(() -> ResourceNotFoundException.of("Product", productId));
    }

    @Transactional(readOnly = true)
    public List<ProductDto> list() {
        return products.findAll(Sort.by("name")).stream().map(mapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public ProductDto get(Long id) {
        return mapper.toDto(require(id));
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
        return mapper.toDto(saved);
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
            throw new BadRequestException("Default environment does not belong to this product");
        }
        if (request.defaultToolId() != null && tools.findByIdAndProductId(request.defaultToolId(), id).isEmpty()) {
            throw new BadRequestException("Default tool does not belong to this product");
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
        return mapper.toDto(products.save(product));
    }

    public void delete(Long id) {
        Product product = require(id);
        if (systems.existsByProductId(id) || workflows.existsByProductId(id)) {
            throw new ConflictException("Product still has systems or workflows; remove them first");
        }
        products.delete(product);
        products.flush();
    }
}
