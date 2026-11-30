package com.flowark.api.catalog;

import com.flowark.api.domain.model.Tool;
import com.flowark.api.web.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Optional;

/**
 * The only way services read tools. Tools belong to an organization; a product sees the ones it uses, and may
 * keep its own attribute entries for each of them (the override).
 */
public interface ToolCatalog {

    /** Tools the product uses, ordered by name. */
    List<Tool> list(Long productId);

    /** The tool when the product uses it. */
    Optional<Tool> find(Long productId, Long id);

    Optional<Tool> findByName(Long productId, String name);

    default Tool require(Long productId, Long id) {
        return find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Tool", id));
    }

    /** The product's own attribute entries for the tool (stored JSON), or null. */
    String overrides(Long productId, Long id);

    /** Every tool of the organization, ordered by name. */
    List<Tool> listInOrganization(Long organizationId);

    Optional<Tool> findInOrganization(Long organizationId, Long id);

    Optional<Tool> findByNameInOrganization(Long organizationId, String name);

    /** Ids of the products that use the tool. */
    List<Long> productIds(Long id);
}
