package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Workflow;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WorkflowRepository extends JpaRepository<Workflow, Long>, JpaSpecificationExecutor<Workflow> {

    Optional<Workflow> findByIdAndProductId(Long id, Long productId);

    boolean existsByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCaseAndIdNot(Long productId, String name, Long id);

    boolean existsByProductId(Long productId);

    List<Workflow> findByProductId(Long productId);

    @Query("select distinct w from Workflow w join w.systems ws where ws.system.id = :systemId order by w.name")
    List<Workflow> findBySystemId(@Param("systemId") Long systemId);
}
