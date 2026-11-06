package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Platform;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlatformRepository extends JpaRepository<Platform, Long> {

    List<Platform> findByProductIdOrderByNameAsc(Long productId);

    Optional<Platform> findByIdAndProductId(Long id, Long productId);

    Optional<Platform> findByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCaseAndIdNot(Long productId, String name, Long id);
}
