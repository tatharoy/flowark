package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.ProductPlatform;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductPlatformLinkRepository extends JpaRepository<ProductPlatform, Long> {

    List<ProductPlatform> findByProductId(Long productId);

    List<ProductPlatform> findByPlatformId(Long platformId);

    Optional<ProductPlatform> findByProductIdAndPlatformId(Long productId, Long platformId);
}
