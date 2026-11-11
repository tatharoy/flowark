package com.flowark.api.catalog;

import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.model.ProductTool;
import com.flowark.api.domain.repository.ProductToolLinkRepository;
import com.flowark.api.domain.repository.ToolRepository;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Organization tools and the product links, stored in the relational database. */
@Component
public class RelationalToolCatalog implements ToolCatalog {

    private final ToolRepository tools;
    private final ProductToolLinkRepository links;

    public RelationalToolCatalog(ToolRepository tools, ProductToolLinkRepository links) {
        this.tools = tools;
        this.links = links;
    }

    @Override
    public List<Tool> list(Long productId) {
        return tools.usedBy(productId);
    }

    @Override
    public Optional<Tool> find(Long productId, Long id) {
        if (id == null || links.findByProductIdAndToolId(productId, id).isEmpty()) {
            return Optional.empty();
        }
        return tools.findById(id);
    }

    @Override
    public Optional<Tool> findByName(Long productId, String name) {
        return list(productId).stream().filter(e -> e.getName().equalsIgnoreCase(name.trim())).findFirst();
    }

    @Override
    public String overrides(Long productId, Long id) {
        return links.findByProductIdAndToolId(productId, id).map(ProductTool::getAttributes).orElse(null);
    }

    @Override
    public List<Tool> listInOrganization(Long organizationId) {
        return tools.findByOrganizationIdOrderByNameAsc(organizationId);
    }

    @Override
    public Optional<Tool> findInOrganization(Long organizationId, Long id) {
        return id == null ? Optional.empty() : tools.findByIdAndOrganizationId(id, organizationId);
    }

    @Override
    public Optional<Tool> findByNameInOrganization(Long organizationId, String name) {
        return tools.findByOrganizationIdAndNameIgnoreCase(organizationId, name.trim());
    }

    @Override
    public List<Long> productIds(Long id) {
        return links.findByToolId(id).stream().map(ProductTool::getProductId).sorted().toList();
    }
}
