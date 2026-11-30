package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Platform;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlatformRepository extends JpaRepository<Platform, Long> {

    List<Platform> findByOrganizationIdOrderByNameAsc(Long organizationId);

    /** Shared platforms of the organization, by name. */
    List<Platform> findByOrganizationIdAndOwnerProductIdIsNullOrderByNameAsc(Long organizationId);

    Optional<Platform> findByIdAndOrganizationId(Long id, Long organizationId);

    Optional<Platform> findByOrganizationIdAndNameIgnoreCase(Long organizationId, String name);

    boolean existsByOrganizationIdAndNameIgnoreCaseAndIdNot(Long organizationId, String name, Long id);

    /** Platforms a product sees: its own private ones and the shared ones it uses, by name. */
    @Query("select p from Platform p where p.ownerProductId = :productId or p.id in "
            + "(select pp.platformId from ProductPlatform pp where pp.productId = :productId) order by p.name")
    List<Platform> visibleTo(@Param("productId") Long productId);
}
