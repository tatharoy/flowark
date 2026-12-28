package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Prompt;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PromptRepository extends JpaRepository<Prompt, Long> {

    List<Prompt> findByProductId(Long productId);

    Optional<Prompt> findByProductIdAndPromptKey(Long productId, String promptKey);
}
