package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.ProductSettings;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductSettingsRepository extends JpaRepository<ProductSettings, Long> {

    Optional<ProductSettings> findByProductId(Long productId);
}
