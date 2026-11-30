package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.model.organization.ProductScopeDto;
import com.flowark.model.organization.ScopeItemDto;
import com.flowark.model.organization.ScopeItemRequest;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Which of its organization's environments and tools a product uses, and the product's own entries for them. */
@Slf4j
@Service
@Transactional
public class ProductScopeService {

    private final ProductService products;
    private final EnvironmentService environmentService;
    private final ToolService toolService;
    private final EnvironmentCatalog environments;
    private final ToolCatalog tools;
    private final PlatformService platformService;
    private final PlatformCatalog platforms;
    private final AttributeSupport attributes;

    public ProductScopeService(ProductService products, EnvironmentService environmentService, ToolService toolService,
                               EnvironmentCatalog environments, ToolCatalog tools, PlatformService platformService,
                               PlatformCatalog platforms, AttributeSupport attributes) {
        this.platformService = platformService;
        this.platforms = platforms;
        this.products = products;
        this.environmentService = environmentService;
        this.toolService = toolService;
        this.environments = environments;
        this.tools = tools;
        this.attributes = attributes;
    }

    @Transactional(readOnly = true)
    public ProductScopeDto get(Long productId) {
        Long organizationId = products.organizationOf(productId);
        Set<Long> usedEnvironments = environments.list(productId).stream().map(e -> e.getId())
                .collect(Collectors.toSet());
        Set<Long> usedTools = tools.list(productId).stream().map(t -> t.getId()).collect(Collectors.toSet());
        List<ScopeItemDto> envs = environments.listInOrganization(organizationId).stream()
                .map(e -> new ScopeItemDto(e.getId(), e.getName(), usedEnvironments.contains(e.getId()),
                        attributes.read(environments.overrides(productId, e.getId())),
                        environments.productIds(e.getId()).size(), false))
                .toList();
        List<ScopeItemDto> toolItems = tools.listInOrganization(organizationId).stream()
                .map(t -> new ScopeItemDto(t.getId(), t.getName(), usedTools.contains(t.getId()),
                        attributes.read(tools.overrides(productId, t.getId())), tools.productIds(t.getId()).size(), false))
                .toList();
        Set<Long> usedPlatforms = platforms.list(productId).stream().map(p -> p.getId()).collect(Collectors.toSet());
        List<ScopeItemDto> platformItems = platforms.listInOrganization(organizationId).stream()
                .filter(p -> p.getOwnerProductId() == null || productId.equals(p.getOwnerProductId()))
                .map(p -> new ScopeItemDto(p.getId(), p.getName(), usedPlatforms.contains(p.getId()),
                        attributes.read(platforms.overrides(productId, p.getId())), platforms.productIds(p).size(),
                        p.getOwnerProductId() != null))
                .toList();
        log.debug("product {} scope in organization {}: {}/{} environments, {}/{} tools, {}/{} platforms in use",
                productId, organizationId, usedEnvironments.size(), envs.size(), usedTools.size(), toolItems.size(),
                usedPlatforms.size(), platformItems.size());
        return new ProductScopeDto(productId, organizationId, envs, toolItems, platformItems);
    }

    public ProductScopeDto useEnvironment(Long productId, Long environmentId, ScopeItemRequest request) {
        environmentService.use(productId, environmentId, request == null ? null : request.attributes());
        return get(productId);
    }

    public ProductScopeDto stopUsingEnvironment(Long productId, Long environmentId) {
        environmentService.stopUsing(productId, environmentId);
        return get(productId);
    }

    public ProductScopeDto useTool(Long productId, Long toolId, ScopeItemRequest request) {
        toolService.use(productId, toolId, request == null ? null : request.attributes());
        return get(productId);
    }

    public ProductScopeDto stopUsingTool(Long productId, Long toolId) {
        toolService.stopUsing(productId, toolId);
        return get(productId);
    }

    public ProductScopeDto usePlatform(Long productId, Long platformId, ScopeItemRequest request) {
        platformService.use(productId, platformId, request == null ? null : request.attributes());
        return get(productId);
    }

    public ProductScopeDto stopUsingPlatform(Long productId, Long platformId) {
        platformService.stopUsing(productId, platformId);
        return get(productId);
    }
}
