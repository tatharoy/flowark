package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.DashboardLink;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DashboardLinkRepository extends JpaRepository<DashboardLink, Long>, JpaSpecificationExecutor<DashboardLink> {

    Optional<DashboardLink> findByIdAndProductId(Long id, Long productId);

    List<DashboardLink> findByProductIdAndEnvironmentIdOrderBySortOrderAscNameAsc(Long productId, Long environmentId);

    boolean existsByProductIdAndSystemIdAndEnvironmentIdAndUrl(Long productId, Long systemId, Long environmentId, String url);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update DashboardLink l set l.workflowId = null where l.workflowId = :workflowId")
    void untagWorkflow(@Param("workflowId") Long workflowId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from DashboardLink l where l.systemId = :systemId")
    void deleteBySystemId(@Param("systemId") Long systemId);

    boolean existsByEnvironmentId(Long environmentId);

    boolean existsByToolId(Long toolId);
}
