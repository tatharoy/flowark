package com.flowark.api.catalog;

import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.ProductPlatform;
import com.flowark.api.domain.repository.PlatformRepository;
import com.flowark.api.domain.repository.ProductPlatformLinkRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Organization platforms and the product links, stored in the relational database. */
@Component
public class RelationalPlatformCatalog implements PlatformCatalog {

    private final PlatformRepository platforms;
    private final ProductPlatformLinkRepository links;

    public RelationalPlatformCatalog(PlatformRepository platforms, ProductPlatformLinkRepository links) {
        this.platforms = platforms;
        this.links = links;
    }

    @Override
    public List<Platform> list(Long productId) {
        return platforms.visibleTo(productId);
    }

    @Override
    public Optional<Platform> find(Long productId, Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return platforms.findById(id).filter(p -> productId.equals(p.getOwnerProductId())
                || links.findByProductIdAndPlatformId(productId, id).isPresent());
    }

    @Override
    public Optional<Platform> findByName(Long productId, String name) {
        return list(productId).stream().filter(p -> p.getName().equalsIgnoreCase(name.trim())).findFirst();
    }

    @Override
    public String overrides(Long productId, Long id) {
        return links.findByProductIdAndPlatformId(productId, id).map(ProductPlatform::getAttributes).orElse(null);
    }

    @Override
    public List<Platform> listInOrganization(Long organizationId) {
        return platforms.findByOrganizationIdOrderByNameAsc(organizationId);
    }

    @Override
    public List<Platform> listSharedInOrganization(Long organizationId) {
        return platforms.findByOrganizationIdAndOwnerProductIdIsNullOrderByNameAsc(organizationId);
    }

    @Override
    public Optional<Platform> findInOrganization(Long organizationId, Long id) {
        return id == null ? Optional.empty() : platforms.findByIdAndOrganizationId(id, organizationId);
    }

    @Override
    public Optional<Platform> findByNameInOrganization(Long organizationId, String name) {
        return platforms.findByOrganizationIdAndNameIgnoreCase(organizationId, name.trim());
    }

    @Override
    public List<Long> productIds(Platform platform) {
        if (platform.getOwnerProductId() != null) {
            return List.of(platform.getOwnerProductId());
        }
        return links.findByPlatformId(platform.getId()).stream().map(ProductPlatform::getProductId).sorted().toList();
    }
}
