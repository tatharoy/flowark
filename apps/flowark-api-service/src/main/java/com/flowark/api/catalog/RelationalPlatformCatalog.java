package com.flowark.api.catalog;

import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.repository.PlatformRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Platforms stored per product in the relational database. */
@Component
public class RelationalPlatformCatalog implements PlatformCatalog {

    private final PlatformRepository platforms;

    public RelationalPlatformCatalog(PlatformRepository platforms) {
        this.platforms = platforms;
    }

    @Override
    public List<Platform> list(Long productId) {
        return platforms.findByProductIdOrderByNameAsc(productId);
    }

    @Override
    public Optional<Platform> find(Long productId, Long id) {
        return platforms.findByIdAndProductId(id, productId);
    }

    @Override
    public Optional<Platform> findByName(Long productId, String name) {
        return platforms.findByProductIdAndNameIgnoreCase(productId, name);
    }
}
