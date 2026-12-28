package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.model.context.ContextField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a saved query needs to know about a product: its Dynatrace log entries, and the service name each application
 * system has there. Never fails for a system that is not deployed: it simply has no service name.
 */
@Component
@Transactional(readOnly = true)
public class DynatraceLogs {

    /** Field names that hold a service name, most specific first. */
    private static final List<String> SERVICE_FIELDS = List.of("service.name", "dt.service.name", "service",
            "k8s.deployment.name", "k8s.workload.name", "dt.kubernetes.workload.name", "servicename", "service_name");

    /** An application or other system of the product, with the service name found for it (or null). */
    public record SystemService(Long id, String name, boolean application, String serviceName) {
    }

    private final ProductService products;
    private final EnvironmentCatalog environments;
    private final PlatformCatalog platforms;
    private final ToolCatalog tools;
    private final SystemRepository systems;
    private final ContextResolver resolver;
    private final InvestigationService investigations;

    public DynatraceLogs(ProductService products, EnvironmentCatalog environments, PlatformCatalog platforms,
                         ToolCatalog tools, SystemRepository systems, ContextResolver resolver,
                         InvestigationService investigations) {
        this.products = products;
        this.environments = environments;
        this.platforms = platforms;
        this.tools = tools;
        this.systems = systems;
        this.resolver = resolver;
        this.investigations = investigations;
    }

    /** Names of the product's Dynatrace log search entries. */
    public List<String> toolNames(Long productId) {
        return logTools(productId).stream().map(Tool::getName).toList();
    }

    /** Every system of the product, with the service name it has in the environment. */
    public List<SystemService> systems(Long productId, Long environmentId) {
        Product product = products.require(productId);
        Environment env = environments.require(productId, environmentId);
        List<Tool> logs = logTools(productId);
        return systems.findByProductId(productId).stream()
                .map(s -> new SystemService(s.getId(), s.getName(), "application".equals(s.getType()),
                        serviceName(product, env, s, logs).orElse(null)))
                .toList();
    }

    private List<Tool> logTools(Long productId) {
        return tools.list(productId).stream()
                .filter(t -> "dynatrace".equalsIgnoreCase(t.getVendor())
                        && investigations.kindsOf(t).contains(LinkKind.LOG_SEARCH))
                .toList();
    }

    private Optional<String> serviceName(Product product, Environment env, SystemEntity system, List<Tool> logs) {
        Platform platform = platforms.find(product.getId(), system.getPlatformId()).orElse(null);
        if (platform == null || logs.isEmpty() || !resolver.deployed(system, platform, env)) {
            return Optional.empty();
        }
        List<Long> covering = resolver.coveringToolIds(product, system, platform);
        Tool tool = logs.stream().filter(t -> covering.contains(t.getId())).findFirst().orElse(logs.get(0));
        String region = resolver.region(env, platform, null).region();
        List<ContextField> fields = resolver.resolve(tool,
                new ContextResolver.Scope(product, env, platform, system, null), region, List.of()).fields();
        for (String name : SERVICE_FIELDS.subList(0, 2)) {
            Optional<String> value = value(fields, f -> name.equalsIgnoreCase(f.fieldName()));
            if (value.isPresent()) {
                return value;
            }
        }
        Optional<String> byRole = value(fields, f -> f.role() == AttributeRole.SERVICE);
        if (byRole.isPresent()) {
            return byRole;
        }
        return SERVICE_FIELDS.stream()
                .flatMap(name -> value(fields, f -> name.equalsIgnoreCase(f.fieldName())).stream()).findFirst();
    }

    private static Optional<String> value(List<ContextField> fields, java.util.function.Predicate<ContextField> wanted) {
        return fields.stream().filter(wanted).map(ContextField::value)
                .filter(v -> v != null && !v.isBlank() && !v.contains("{")).findFirst();
    }
}
