package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.ProductPlatform;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.repository.PlatformRepository;
import com.flowark.api.domain.repository.ProductPlatformLinkRepository;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.platform.PlatformRequest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns platforms. A platform belongs to an organization and is either <em>shared</em> (each product of the
 * organization chooses the ones it uses, optionally with its own attribute entries) or <em>private</em> to one
 * product. Every other service reads them through {@link PlatformCatalog}.
 *
 * <p>The product-scoped methods keep the product API working: creating under a product creates a private platform (or
 * starts using the shared one with that name), updating a shared platform changes it for every product that uses it,
 * and deleting a shared one under a product only stops using it. Names are unique within the organization.
 */
@Slf4j
@Service
@Transactional
public class PlatformService {

    private final ProductService products;
    private final ProductRepository productRepository;
    private final OrganizationService organizations;
    private final PlatformRepository platforms;
    private final ProductPlatformLinkRepository links;
    private final PlatformCatalog catalog;
    private final EnvironmentCatalog environments;
    private final SystemRepository systems;
    private final AttributeSupport attributes;
    private final JsonSupport json;
    private final DtoMapper mapper;

    public PlatformService(ProductService products, ProductRepository productRepository,
                           OrganizationService organizations, PlatformRepository platforms,
                           ProductPlatformLinkRepository links, PlatformCatalog catalog,
                           EnvironmentCatalog environments, SystemRepository systems, AttributeSupport attributes,
                           JsonSupport json, DtoMapper mapper) {
        this.products = products;
        this.productRepository = productRepository;
        this.organizations = organizations;
        this.platforms = platforms;
        this.links = links;
        this.catalog = catalog;
        this.environments = environments;
        this.systems = systems;
        this.attributes = attributes;
        this.json = json;
        this.mapper = mapper;
    }

    private PlatformDto toDto(Platform platform, Long productId) {
        List<AttributeEntry> own = productId == null || platform.getOwnerProductId() != null ? List.of()
                : attributes.read(catalog.overrides(productId, platform.getId()));
        return mapper.toDto(platform, catalog.productIds(platform), own);
    }

    // ---- organization -------------------------------------------------------------------------------------------

    /** The platforms the organization shares; private ones belong to their product and are not listed here. */
    @Transactional(readOnly = true)
    public List<PlatformDto> listInOrganization(Long organizationId) {
        organizations.require(organizationId);
        return catalog.listSharedInOrganization(organizationId).stream().map(p -> toDto(p, null)).toList();
    }

    @Transactional(readOnly = true)
    public PlatformDto getInOrganization(Long organizationId, Long id) {
        return toDto(requireShared(organizationId, id), null);
    }

    @Transactional(readOnly = true)
    public Platform requireShared(Long organizationId, Long id) {
        organizations.require(organizationId);
        return catalog.findInOrganization(organizationId, id).filter(p -> p.getOwnerProductId() == null)
                .orElseThrow(() -> ResourceNotFoundException.of("Platform", id));
    }

    public PlatformDto createInOrganization(Long organizationId, PlatformRequest request) {
        organizations.require(organizationId);
        String name = requireName(request);
        requireFreeName(organizationId, name, null);
        Platform platform = new Platform();
        platform.setOrganizationId(organizationId);
        apply(platform, name, request);
        return toDto(platforms.save(platform), null);
    }

    public PlatformDto updateInOrganization(Long organizationId, Long id, PlatformRequest request) {
        Platform platform = requireShared(organizationId, id);
        String name = requireName(request);
        requireFreeName(organizationId, name, id);
        apply(platform, name, request);
        return toDto(platforms.save(platform), null);
    }

    /** Refused with 409 while a product uses it or a system runs on it; the message names them. */
    public void deleteInOrganization(Long organizationId, Long id) {
        Platform platform = requireShared(organizationId, id);
        List<String> using = links.findByPlatformId(id).stream()
                .map(l -> productRepository.findById(l.getProductId()).map(p -> p.getName()).orElse("?"))
                .sorted().toList();
        if (!using.isEmpty()) {
            throw new ConflictException("Platform '" + platform.getName() + "' is used by product(s) "
                    + String.join(", ", using) + " and cannot be deleted", using);
        }
        refuseWhileSystemsRun(platform);
        platforms.delete(platform);
    }

    // ---- product ------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<PlatformDto> list(Long productId) {
        products.require(productId);
        return catalog.list(productId).stream().map(p -> toDto(p, productId)).toList();
    }

    @Transactional(readOnly = true)
    public PlatformDto get(Long productId, Long id) {
        return toDto(require(productId, id), productId);
    }

    @Transactional(readOnly = true)
    public Platform require(Long productId, Long id) {
        products.require(productId);
        return catalog.find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Platform", id));
    }

    /**
     * Creates a platform private to the product. When the organization already shares one with that name, the product
     * starts using it instead and the other fields of the request are ignored.
     */
    public PlatformDto create(Long productId, PlatformRequest request) {
        Long organizationId = products.organizationOf(productId);
        String name = requireName(request);
        if (catalog.findByName(productId, name).isPresent()) {
            throw new ConflictException("A platform named '" + name + "' already exists");
        }
        Platform shared = catalog.findByNameInOrganization(organizationId, name).orElse(null);
        if (shared != null) {
            if (shared.getOwnerProductId() != null) {
                throw new ConflictException("'" + name + "' is a private platform of another product; use another name");
            }
            link(productId, shared.getId());
            return toDto(shared, productId);
        }
        Platform platform = new Platform();
        platform.setOrganizationId(organizationId);
        platform.setOwnerProductId(productId);
        apply(platform, name, request);
        return toDto(platforms.save(platform), productId);
    }

    /** Uses the platform with that name, creating a private one first; used by the importers. */
    public Platform findOrCreate(Long productId, String name, DeploymentModel model) {
        return catalog.findByName(productId, name).orElseGet(() -> {
            Long organizationId = products.organizationOf(productId);
            Platform shared = catalog.findByNameInOrganization(organizationId, name).orElse(null);
            if (shared != null && shared.getOwnerProductId() == null) {
                link(productId, shared.getId());
                return shared;
            }
            if (shared != null) {
                throw new ConflictException("'" + name + "' is a private platform of another product");
            }
            Platform platform = new Platform();
            platform.setOrganizationId(organizationId);
            platform.setOwnerProductId(productId);
            platform.setName(name);
            platform.setDeploymentModel(model.value());
            return platforms.save(platform);
        });
    }

    /** Changes the platform; a shared one changes for every product that uses it. */
    public PlatformDto update(Long productId, Long id, PlatformRequest request) {
        Platform platform = require(productId, id);
        String name = requireName(request);
        requireFreeName(platform.getOrganizationId(), name, id);
        apply(platform, name, request);
        return toDto(platforms.save(platform), productId);
    }

    /** A private platform is deleted; a shared one is only removed from the product. Refused while systems use it. */
    public void delete(Long productId, Long id) {
        Platform platform = require(productId, id);
        if (platform.getOwnerProductId() == null) {
            stopUsing(productId, id);
            return;
        }
        refuseWhileSystemsRun(platform);
        platforms.delete(platform);
    }

    /** Starts using a shared platform, or replaces the product's own attribute entries for it. Idempotent. */
    public PlatformDto use(Long productId, Long id, List<AttributeEntry> overrides) {
        Long organizationId = products.organizationOf(productId);
        Platform platform = requireShared(organizationId, id);
        ProductPlatform link = link(productId, id);
        link.setAttributes(attributes.store(attributes.normalizeInOrganization(organizationId, overrides,
                locationNames(platform))));
        return toDto(platform, productId);
    }

    /** Refused while a system of the product runs on the platform. A private platform cannot be stopped. */
    public void stopUsing(Long productId, Long id) {
        Platform platform = require(productId, id);
        if (platform.getOwnerProductId() != null) {
            throw new ConflictException("Platform '" + platform.getName() + "' is private to this product: delete it "
                    + "instead");
        }
        List<String> using = systems.findByPlatformId(id).stream().filter(s -> productId.equals(s.getProductId()))
                .map(SystemEntity::getName).toList();
        if (!using.isEmpty()) {
            log.debug("product {} cannot stop using platform {}: {} system(s) run on it", productId, id, using.size());
            throw new ConflictException("Platform '" + platform.getName() + "' is used by " + using.size()
                    + " system(s): " + String.join(", ", using) + ". Move or delete them first.", using);
        }
        links.findByProductIdAndPlatformId(productId, id).ifPresent(links::delete);
        log.debug("product {} stopped using platform {}", productId, id);
    }

    /** Writes the product's own attribute entries (already canonical JSON) for a shared platform it uses. */
    public void storeOverrides(Long productId, Long id, String stored) {
        links.findByProductIdAndPlatformId(productId, id).ifPresent(l -> l.setAttributes(stored));
    }

    private ProductPlatform link(Long productId, Long platformId) {
        return links.findByProductIdAndPlatformId(productId, platformId).orElseGet(() -> {
            ProductPlatform link = new ProductPlatform();
            link.setProductId(productId);
            link.setPlatformId(platformId);
            return links.save(link);
        });
    }

    private void refuseWhileSystemsRun(Platform platform) {
        List<String> using = systems.findByPlatformId(platform.getId()).stream().map(SystemEntity::getName).toList();
        if (!using.isEmpty()) {
            throw new ConflictException("Platform '" + platform.getName() + "' is used by " + using.size()
                    + " system(s): " + String.join(", ", using) + ". Move or delete them first.", using);
        }
    }

    private void requireFreeName(Long organizationId, String name, Long exceptId) {
        if (platforms.existsByOrganizationIdAndNameIgnoreCaseAndIdNot(organizationId, name,
                Objects.requireNonNullElse(exceptId, -1L))) {
            throw new ConflictException("A platform named '" + name + "' already exists in the organization");
        }
    }

    private static String requireName(PlatformRequest request) {
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Platform name must not be blank");
        }
        return name;
    }

    private Set<String> locationNames(Platform platform) {
        Set<String> names = new LinkedHashSet<>();
        mapper.toDto(platform).locations().forEach(l -> names.add(l.name()));
        return names;
    }

    private void apply(Platform platform, String name, PlatformRequest request) {
        boolean shared = platform.getOwnerProductId() == null;
        Long organizationId = platform.getOrganizationId();
        boolean cloud = request.deploymentModel() == DeploymentModel.CLOUD;
        if (cloud && request.provider() == null) {
            throw new BadRequestException("A cloud platform needs a provider (azure, aws, gcp or other)");
        }
        if (!cloud && request.provider() != null) {
            throw new BadRequestException("A provider is only allowed for cloud platforms");
        }
        List<Location> locations = locations(request.locations());
        Set<Long> envIds = new LinkedHashSet<>();
        if (request.environmentIds() != null) {
            for (Long envId : request.environmentIds()) {
                boolean known = shared ? environments.findInOrganization(organizationId, envId).isPresent()
                        : environments.find(platform.getOwnerProductId(), envId).isPresent();
                if (!known) {
                    throw new BadRequestException("Environment " + envId + " does not belong to this "
                            + (shared ? "organization" : "product"));
                }
                envIds.add(envId);
            }
        }
        Set<String> locationNames = new LinkedHashSet<>();
        locations.forEach(l -> locationNames.add(l.name()));
        platform.setName(name);
        platform.setDescription(TextSanitizer.clean(request.description()));
        platform.setDeploymentModel(request.deploymentModel().value());
        platform.setProvider(request.provider() == null ? null : request.provider().value());
        platform.setType(request.type() == null ? null : request.type().value());
        platform.setLocations(locations.isEmpty() ? null : json.write(locations));
        platform.setEnvironments(envIds.isEmpty() ? null : json.write(envIds));
        if (shared) {
            platform.setAttributes(attributes.store(attributes.normalizeInOrganization(organizationId,
                    request.attributes(), locationNames)));
            platform.setDashboards(attributes.store(attributes.normalizeDashboardsInOrganization(organizationId,
                    request.dashboards(), locationNames)));
        } else {
            Long productId = platform.getOwnerProductId();
            platform.setAttributes(attributes.store(attributes.normalize(productId, request.attributes(),
                    locationNames)));
            platform.setDashboards(attributes.store(attributes.normalizeDashboards(productId, request.dashboards(),
                    locationNames)));
        }
        platform.setMetadata(mapper.writeMetadata(request.metadata()));
    }

    private static List<Location> locations(List<Location> requested) {
        List<Location> out = new ArrayList<>();
        if (requested == null) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<>();
        int defaults = 0;
        for (Location location : requested) {
            String name = TextSanitizer.clean(location.name());
            if (name == null) {
                throw new BadRequestException("A location needs a name");
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                throw new BadRequestException("Location '" + name + "' is listed twice");
            }
            defaults += location.defaultLocation() ? 1 : 0;
            out.add(new Location(name, TextSanitizer.clean(location.label()), location.defaultLocation()));
        }
        if (defaults > 1) {
            throw new BadRequestException("At most one location can be the default");
        }
        return out;
    }
}
