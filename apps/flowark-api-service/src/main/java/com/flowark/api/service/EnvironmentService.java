package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.ProductEnvironment;
import com.flowark.api.domain.repository.EnvironmentRepository;
import com.flowark.api.domain.repository.ProductEnvironmentLinkRepository;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns environments. They belong to an organization; a product uses some of them (a link row that may carry the
 * product's own attribute entries). Every other service reads them through {@link EnvironmentCatalog}.
 *
 * <p>The product-scoped methods keep the product API working: creating under a product creates the environment in
 * the product's organization (or starts using the one with that name), updating changes the organization's
 * environment for every product that uses it, and deleting under a product only stops using it.
 */
@Slf4j
@Service
@Transactional
public class EnvironmentService {

    private final ProductService products;
    private final ProductRepository productRepository;
    private final OrganizationService organizations;
    private final EnvironmentRepository environments;
    private final ProductEnvironmentLinkRepository links;
    private final EnvironmentCatalog catalog;
    private final PlatformCatalog platformCatalog;
    private final AttributeSupport attributes;
    private final DtoMapper mapper;

    public EnvironmentService(ProductService products, ProductRepository productRepository,
                              OrganizationService organizations, EnvironmentRepository environments,
                              ProductEnvironmentLinkRepository links, EnvironmentCatalog catalog,
                              PlatformCatalog platformCatalog, AttributeSupport attributes, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.organizations = organizations;
        this.environments = environments;
        this.links = links;
        this.catalog = catalog;
        this.platformCatalog = platformCatalog;
        this.attributes = attributes;
        this.mapper = mapper;
    }

    private EnvironmentDto toDto(Environment env) {
        return mapper.toDto(env, catalog.productIds(env.getId()));
    }

    // ---- organization -------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<EnvironmentDto> listInOrganization(Long organizationId) {
        organizations.require(organizationId);
        return catalog.listInOrganization(organizationId).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public EnvironmentDto getInOrganization(Long organizationId, Long id) {
        return toDto(requireInOrganization(organizationId, id));
    }

    @Transactional(readOnly = true)
    public Environment requireInOrganization(Long organizationId, Long id) {
        organizations.require(organizationId);
        return catalog.findInOrganization(organizationId, id)
                .orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
    }

    public EnvironmentDto createInOrganization(Long organizationId, EnvironmentRequest request) {
        organizations.require(organizationId);
        return toDto(create(organizationId, requireName(request), request));
    }

    public EnvironmentDto updateInOrganization(Long organizationId, Long id, EnvironmentRequest request) {
        Environment env = requireInOrganization(organizationId, id);
        String name = requireName(request);
        if (environments.existsByOrganizationIdAndNameIgnoreCaseAndIdNot(organizationId, name, id)) {
            throw new ConflictException("Environment '" + name + "' already exists in the organization");
        }
        apply(env, name, request);
        return toDto(environments.save(env));
    }

    /** Refused with 409 while a product uses the environment; the message names the products. */
    public void deleteInOrganization(Long organizationId, Long id) {
        Environment env = requireInOrganization(organizationId, id);
        List<String> using = links.findByEnvironmentId(id).stream()
                .map(l -> productRepository.findById(l.getProductId()).map(p -> p.getName()).orElse("?"))
                .sorted().toList();
        if (!using.isEmpty()) {
            log.debug("environment {} cannot be deleted: used by {} product(s)", id, using.size());
            throw new ConflictException("Environment '" + env.getName() + "' is used by product(s) "
                    + String.join(", ", using) + " and cannot be deleted", using);
        }
        environments.delete(env);
    }

    private Environment create(Long organizationId, String name, EnvironmentRequest request) {
        if (catalog.findByNameInOrganization(organizationId, name).isPresent()) {
            throw new ConflictException("Environment '" + name + "' already exists in the organization");
        }
        Environment env = new Environment();
        env.setOrganizationId(organizationId);
        apply(env, name, request);
        return environments.save(env);
    }

    // ---- product ------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<EnvironmentDto> list(Long productId) {
        products.require(productId);
        return catalog.list(productId).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public EnvironmentDto get(Long productId, Long id) {
        return toDto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Environment require(Long productId, Long id) {
        products.require(productId);
        return catalog.find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
    }

    /**
     * Creates the environment in the product's organization and starts using it. When the organization already has
     * one with that name, the product starts using that one instead and the other fields of the request are ignored.
     */
    public EnvironmentDto create(Long productId, EnvironmentRequest request) {
        Long organizationId = products.organizationOf(productId);
        String name = requireName(request);
        if (catalog.findByName(productId, name).isPresent()) {
            throw new ConflictException("Environment '" + name + "' already exists");
        }
        Environment env = catalog.findByNameInOrganization(organizationId, name)
                .orElseGet(() -> create(organizationId, name, request));
        link(productId, env.getId(), null);
        return toDto(env);
    }

    /** Uses the environment with that name, creating it in the organization first; used by the setup wizard. */
    public Environment findOrCreate(Long productId, String name) {
        return catalog.findByName(productId, name).orElseGet(() -> {
            Long organizationId = products.organizationOf(productId);
            Environment env = catalog.findByNameInOrganization(organizationId, name).orElseGet(() -> {
                Environment created = new Environment();
                created.setOrganizationId(organizationId);
                created.setName(name);
                return environments.save(created);
            });
            link(productId, env.getId(), null);
            return env;
        });
    }

    /** Changes the organization's environment, so every product that uses it sees the change. */
    public EnvironmentDto update(Long productId, Long id, EnvironmentRequest request) {
        require(productId, id);
        return updateInOrganization(products.organizationOf(productId), id, request);
    }

    /** Stops using the environment in the product; the organization keeps it. */
    public void delete(Long productId, Long id) {
        stopUsing(productId, id);
    }

    /** Writes the product's own attribute entries (already canonical JSON) for an item the product uses. */
    public void storeOverrides(Long productId, Long id, String stored) {
        links.findByProductIdAndEnvironmentId(productId, id).ifPresent(l -> l.setAttributes(stored));
    }

    /** Starts using an organization environment, or replaces the product's own attribute entries for it. */
    public void use(Long productId, Long id, List<AttributeEntry> overrides) {
        Long organizationId = products.organizationOf(productId);
        catalog.findInOrganization(organizationId, id).orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
        ProductEnvironment link = link(productId, id, null);
        link.setAttributes(attributes.store(attributes.normalize(productId, overrides, null)));
    }

    /** Refused while a platform of the product lists the environment; clears it as the default environment. */
    public void stopUsing(Long productId, Long id) {
        Environment env = require(productId, id);
        List<String> using = platformCatalog.list(productId).stream()
                .filter(p -> productId.equals(p.getOwnerProductId()) && mapper.environmentIds(p).contains(id))
                .map(Platform::getName).toList();
        if (!using.isEmpty()) {
            log.debug("product {} cannot stop using environment {}: still listed by {} platform(s)", productId, id,
                    using.size());
            throw new ConflictException("Environment '" + env.getName() + "' is used by platform(s) "
                    + String.join(", ", using) + " and cannot be removed from the product", using);
        }
        productRepository.findById(productId).ifPresent(p -> {
            if (id.equals(p.getDefaultEnvironmentId())) {
                p.setDefaultEnvironmentId(null);
            }
        });
        links.findByProductIdAndEnvironmentId(productId, id).ifPresent(links::delete);
        log.debug("product {} stopped using environment {}", productId, id);
    }

    private ProductEnvironment link(Long productId, Long environmentId, String overrides) {
        return links.findByProductIdAndEnvironmentId(productId, environmentId).orElseGet(() -> {
            ProductEnvironment link = new ProductEnvironment();
            link.setProductId(productId);
            link.setEnvironmentId(environmentId);
            link.setAttributes(overrides);
            return links.save(link);
        });
    }

    private static String requireName(EnvironmentRequest request) {
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Environment name must not be blank");
        }
        return name;
    }

    private void apply(Environment env, String name, EnvironmentRequest request) {
        env.setName(name);
        env.setLabel(TextSanitizer.clean(request.label()));
        env.setMultiRegion(request.multiRegion());
        env.setAttributes(attributes.store(attributes.normalizeInOrganization(env.getOrganizationId(),
                request.attributes())));
        env.setMetadata(mapper.writeMetadata(request.metadata()));
    }
}
