package com.flowark.api.catalog;

import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.repository.EnvironmentRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Environments stored per product in the relational database. */
@Component
public class RelationalEnvironmentCatalog implements EnvironmentCatalog {

    private final EnvironmentRepository environments;

    public RelationalEnvironmentCatalog(EnvironmentRepository environments) {
        this.environments = environments;
    }

    @Override
    public List<Environment> list(Long productId) {
        return environments.findByProductIdOrderByIdAsc(productId);
    }

    @Override
    public Optional<Environment> find(Long productId, Long id) {
        return environments.findByIdAndProductId(id, productId);
    }

    @Override
    public Optional<Environment> findByName(Long productId, String name) {
        return environments.findByProductIdAndNameIgnoreCase(productId, name);
    }
}
