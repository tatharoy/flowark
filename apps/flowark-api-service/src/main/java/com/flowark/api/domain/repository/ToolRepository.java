package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Tool;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ToolRepository extends JpaRepository<Tool, Long> {

    List<Tool> findByProductIdOrderByNameAsc(Long productId);

    Optional<Tool> findByIdAndProductId(Long id, Long productId);

    Optional<Tool> findByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCase(Long productId, String name);

    boolean existsByProductIdAndNameIgnoreCaseAndIdNot(Long productId, String name, Long id);
}
