package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Tool;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ToolRepository extends JpaRepository<Tool, Long> {

    List<Tool> findByOrganizationIdOrderByNameAsc(Long organizationId);

    Optional<Tool> findByIdAndOrganizationId(Long id, Long organizationId);

    Optional<Tool> findByOrganizationIdAndNameIgnoreCase(Long organizationId, String name);

    boolean existsByOrganizationIdAndNameIgnoreCaseAndIdNot(Long organizationId, String name, Long id);

    long countByOrganizationId(Long organizationId);

    /** The tools a product uses, by name. */
    @Query("select t from Tool t where t.id in "
            + "(select pt.toolId from ProductTool pt where pt.productId = :productId) order by t.name")
    List<Tool> usedBy(@Param("productId") Long productId);
}
