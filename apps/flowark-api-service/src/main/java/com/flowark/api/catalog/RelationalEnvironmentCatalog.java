package com.flowark.api.catalog;

import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.ProductEnvironment;
import com.flowark.api.domain.repository.ProductEnvironmentLinkRepository;
import com.flowark.api.domain.repository.EnvironmentRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Organization environments and the product links, stored in the relational database. */
@Component
public class RelationalEnvironmentCatalog implements EnvironmentCatalog {

    private final EnvironmentRepository environments;
    private final ProductEnvironmentLinkRepository links;

    public RelationalEnvironmentCatalog(EnvironmentRepository environments, ProductEnvironmentLinkRepository links) {
        this.environments = environments;
        this.links = links;
    }

    @Override
    public List<Environment> list(Long productId) {
        return environments.usedBy(productId);
    }

    @Override
    public Optional<Environment> find(Long productId, Long id) {
        if (id == null || links.findByProductIdAndEnvironmentId(productId, id).isEmpty()) {
            return Optional.empty();
        }
        return environments.findById(id);
    }

    @Override
    public Optional<Environment> findByName(Long productId, String name) {
        return list(productId).stream().filter(e -> e.getName().equalsIgnoreCase(name.trim())).findFirst();
    }

    @Override
    public String overrides(Long productId, Long id) {
        return links.findByProductIdAndEnvironmentId(productId, id).map(ProductEnvironment::getAttributes).orElse(null);
    }

    @Override
    public List<Environment> listInOrganization(Long organizationId) {
        return environments.findByOrganizationIdOrderByIdAsc(organizationId);
    }

    @Override
    public Optional<Environment> findInOrganization(Long organizationId, Long id) {
        return id == null ? Optional.empty() : environments.findByIdAndOrganizationId(id, organizationId);
    }

    @Override
    public Optional<Environment> findByNameInOrganization(Long organizationId, String name) {
        return environments.findByOrganizationIdAndNameIgnoreCase(organizationId, name.trim());
    }

    @Override
    public List<Long> productIds(Long id) {
        return links.findByEnvironmentId(id).stream().map(ProductEnvironment::getProductId).sorted().toList();
    }
}
