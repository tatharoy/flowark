package com.flowark.api.domain.repository;

import com.flowark.api.domain.model.Product;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, Long> {

    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);

    List<Product> findByOrganizationIdOrderByNameAsc(Long organizationId);

    long countByOrganizationId(Long organizationId);
}
