package com.flowark.api.catalog;

import com.flowark.api.domain.model.Platform;
import com.flowark.api.web.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Optional;

/**
 * The only way services read platforms; see {@link EnvironmentCatalog} for why. A platform belongs to an organization.
 * It is either shared (the products of the organization choose it) or private to one product. A product sees its own
 * private platforms and the shared ones it uses.
 */
public interface PlatformCatalog {

    /** Platforms visible to the product (private and used), ordered by name. */
    List<Platform> list(Long productId);

    Optional<Platform> find(Long productId, Long id);

    Optional<Platform> findByName(Long productId, String name);

    default Platform require(Long productId, Long id) {
        return find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Platform", id));
    }

    /** The product's own attribute entries for a shared platform it uses (stored JSON), or null. */
    String overrides(Long productId, Long id);

    /** Every platform of the organization, shared and private, by name. */
    List<Platform> listInOrganization(Long organizationId);

    /** Only the platforms shared by the organization, by name. */
    List<Platform> listSharedInOrganization(Long organizationId);

    Optional<Platform> findInOrganization(Long organizationId, Long id);

    Optional<Platform> findByNameInOrganization(Long organizationId, String name);

    /** Ids of the products that use the platform: the owner of a private one, the choosers of a shared one. */
    List<Long> productIds(Platform platform);
}
