package com.flowark.api.catalog;

import com.flowark.api.domain.model.Environment;
import com.flowark.api.web.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Optional;

/**
 * The only way services read environments. Today an environment belongs to one product; when environments move
 * to an enterprise shared by many products, only the implementation changes.
 */
public interface EnvironmentCatalog {

    /** Environments visible to the product, in creation order. */
    List<Environment> list(Long productId);

    Optional<Environment> find(Long productId, Long id);

    Optional<Environment> findByName(Long productId, String name);

    default Environment require(Long productId, Long id) {
        return find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Environment", id));
    }
}
