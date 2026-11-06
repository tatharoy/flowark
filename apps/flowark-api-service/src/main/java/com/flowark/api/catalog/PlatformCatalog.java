package com.flowark.api.catalog;

import com.flowark.api.domain.model.Platform;
import com.flowark.api.web.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Optional;

/** The only way services read platforms; see {@link EnvironmentCatalog} for why. */
public interface PlatformCatalog {

    /** Platforms visible to the product, ordered by name. */
    List<Platform> list(Long productId);

    Optional<Platform> find(Long productId, Long id);

    Optional<Platform> findByName(Long productId, String name);

    default Platform require(Long productId, Long id) {
        return find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Platform", id));
    }
}
