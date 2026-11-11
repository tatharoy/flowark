package com.flowark.api.catalog;

import com.flowark.api.domain.model.Environment;
import com.flowark.api.web.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Optional;

/**
 * The only way services read environments. Environments belong to an organization; a product sees the ones it uses, and may
 * keep its own attribute entries for each of them (the override).
 */
public interface EnvironmentCatalog {

    /** Environments the product uses, in creation order. */
    List<Environment> list(Long productId);

    /** The env when the product uses it. */
    Optional<Environment> find(Long productId, Long id);

    Optional<Environment> findByName(Long productId, String name);

    default Environment require(Long productId, Long id) {
        return find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
    }

    /** The product's own attribute entries for the env (stored JSON), or null. */
    String overrides(Long productId, Long id);

    /** Every env of the organization, in creation order. */
    List<Environment> listInOrganization(Long organizationId);

    Optional<Environment> findInOrganization(Long organizationId, Long id);

    Optional<Environment> findByNameInOrganization(Long organizationId, String name);

    /** Ids of the products that use the env. */
    List<Long> productIds(Long id);
}
