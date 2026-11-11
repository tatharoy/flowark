package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.ProductEnvironment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductEnvironmentLinkRepository extends JpaRepository<ProductEnvironment, Long> {

    List<ProductEnvironment> findByProductId(Long productId);

    List<ProductEnvironment> findByEnvironmentId(Long id);

    Optional<ProductEnvironment> findByProductIdAndEnvironmentId(Long productId, Long id);

    boolean existsByEnvironmentId(Long id);
}
