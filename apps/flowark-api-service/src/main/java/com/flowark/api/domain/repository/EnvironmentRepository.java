package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Environment;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EnvironmentRepository extends JpaRepository<Environment, Long> {

    /** Environments in the order they were created (typically dev, staging, production). */
    List<Environment> findByProductIdOrderByIdAsc(Long productId);

    Optional<Environment> findByIdAndProductId(Long id, Long productId);

    Optional<Environment> findByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCaseAndIdNot(Long productId, String name, Long id);
}
