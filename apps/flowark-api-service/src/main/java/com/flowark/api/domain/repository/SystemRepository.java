package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.SystemEntity;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface SystemRepository extends JpaRepository<SystemEntity, Long>, JpaSpecificationExecutor<SystemEntity> {

    Optional<SystemEntity> findByIdAndProductId(Long id, Long productId);

    Optional<SystemEntity> findByProductIdAndNameIgnoreCase(Long productId, String name);

    List<SystemEntity> findByProductId(Long productId);

    boolean existsByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCaseAndIdNot(Long productId, String name, Long id);

    boolean existsByPlatformId(Long platformId);

    List<SystemEntity> findByPlatformId(Long platformId);

    boolean existsByProductId(Long productId);
}
