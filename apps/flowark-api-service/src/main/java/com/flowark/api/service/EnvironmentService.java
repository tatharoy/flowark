package com.flowark.api.service;

import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.repository.DashboardLinkRepository;
import com.flowark.api.domain.repository.EnvironmentRepository;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.SystemRepository;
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

@Service
@Transactional
public class EnvironmentService {

    private final ProductService products;
    private final ProductRepository productRepository;
    private final EnvironmentRepository environments;
    private final SystemRepository systems;
    private final DashboardLinkRepository dashboardLinks;
    private final DtoMapper mapper;

    public EnvironmentService(ProductService products, ProductRepository productRepository,
                              EnvironmentRepository environments, SystemRepository systems,
                              DashboardLinkRepository dashboardLinks, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.environments = environments;
        this.systems = systems;
        this.dashboardLinks = dashboardLinks;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<EnvironmentDto> list(Long productId) {
        products.require(productId);
        return environments.findByProductIdOrderBySortOrderAscNameAsc(productId).stream().map(mapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public EnvironmentDto get(Long productId, Long id) {
        return mapper.toDto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Environment require(Long productId, Long id) {
        products.require(productId);
        return environments.findByIdAndProductId(id, productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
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
        return environments.findByProductIdAndNameIgnoreCase(productId, name).orElseGet(() -> {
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
        if (systems.usesEnvironment(id) || dashboardLinks.existsByEnvironmentId(id)) {
            throw new ConflictException("Environment '" + env.getName()
                    + "' is used by systems or dashboard links and cannot be deleted");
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

    private static void apply(Environment env, String name, EnvironmentRequest request) {
        env.setName(name);
        env.setLabel(TextSanitizer.clean(request.label()));
        env.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
    }
}
