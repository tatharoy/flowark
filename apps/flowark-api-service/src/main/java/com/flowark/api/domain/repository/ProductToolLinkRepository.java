package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.ProductTool;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductToolLinkRepository extends JpaRepository<ProductTool, Long> {

    List<ProductTool> findByProductId(Long productId);

    List<ProductTool> findByToolId(Long id);

    Optional<ProductTool> findByProductIdAndToolId(Long productId, Long id);

    boolean existsByToolId(Long id);
}
