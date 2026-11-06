package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.repository.EnvironmentRepository;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.environment.EnvironmentRequest;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns the environments of a product; every other service reads them through {@link EnvironmentCatalog}. */
@Service
@Transactional
public class EnvironmentService {

    private final ProductService products;
    private final ProductRepository productRepository;
    private final EnvironmentRepository environments;
    private final EnvironmentCatalog catalog;
    private final PlatformCatalog platformCatalog;
    private final AttributeSupport attributes;
    private final DtoMapper mapper;

    public EnvironmentService(ProductService products, ProductRepository productRepository,
                              EnvironmentRepository environments, EnvironmentCatalog catalog,
                              PlatformCatalog platformCatalog, AttributeSupport attributes, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.environments = environments;
        this.catalog = catalog;
        this.platformCatalog = platformCatalog;
        this.attributes = attributes;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<EnvironmentDto> list(Long productId) {
        products.require(productId);
        return catalog.list(productId).stream().map(mapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public EnvironmentDto get(Long productId, Long id) {
        return mapper.toDto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Environment require(Long productId, Long id) {
        products.require(productId);
        return catalog.find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
    }

    public EnvironmentDto create(Long productId, EnvironmentRequest request) {
        products.require(productId);
        String name = requireName(request);
        if (environments.existsByProductIdAndNameIgnoreCase(productId, name)) {
            throw new ConflictException("Environment '" + name + "' already exists");
        }
        Environment env = new Environment();
        env.setProductId(productId);
        apply(env, name, request);
        return mapper.toDto(environments.save(env));
    }

    /** Creates the environment when it does not exist yet; used by the setup wizard. */
    public Environment findOrCreate(Long productId, String name) {
        return catalog.findByName(productId, name).orElseGet(() -> {
            Environment env = new Environment();
            env.setProductId(productId);
            env.setName(name);
            return environments.save(env);
        });
    }

    public EnvironmentDto update(Long productId, Long id, EnvironmentRequest request) {
        Environment env = require(productId, id);
        String name = requireName(request);
        if (environments.existsByProductIdAndNameIgnoreCaseAndIdNot(productId, name, id)) {
            throw new ConflictException("Environment '" + name + "' already exists");
        }
        apply(env, name, request);
        return mapper.toDto(environments.save(env));
    }

    public void delete(Long productId, Long id) {
        Environment env = require(productId, id);
        List<String> using = platformCatalog.list(productId).stream()
                .filter(p -> mapper.environmentIds(p).contains(id)).map(Platform::getName).toList();
        if (!using.isEmpty()) {
            throw new ConflictException("Environment '" + env.getName() + "' is used by platform(s) "
                    + String.join(", ", using) + " and cannot be deleted", using);
        }
        productRepository.findById(productId).ifPresent(p -> {
            if (id.equals(p.getDefaultEnvironmentId())) {
                p.setDefaultEnvironmentId(null);
            }
        });
        environments.delete(env);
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
        env.setAttributes(attributes.store(attributes.normalize(env.getProductId(), request.attributes(), null)));
        env.setMetadata(mapper.writeMetadata(request.metadata()));
    }
}
