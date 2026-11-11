package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Environment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EnvironmentRepository extends JpaRepository<Environment, Long> {

    /** Environments in the order they were created (typically dev, staging, production). */
    List<Environment> findByOrganizationIdOrderByIdAsc(Long organizationId);

    Optional<Environment> findByIdAndOrganizationId(Long id, Long organizationId);

    Optional<Environment> findByOrganizationIdAndNameIgnoreCase(Long organizationId, String name);

    boolean existsByOrganizationIdAndNameIgnoreCaseAndIdNot(Long organizationId, String name, Long id);

    long countByOrganizationId(Long organizationId);

    /** The environments a product uses, in creation order. */
    @Query("select e from Environment e where e.id in "
            + "(select pe.environmentId from ProductEnvironment pe where pe.productId = :productId) order by e.id")
    List<Environment> usedBy(@Param("productId") Long productId);
}
