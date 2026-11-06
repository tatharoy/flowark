package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.repository.PlatformRepository;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.platform.Location;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.platform.PlatformRequest;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns the platforms of a product; every other service reads them through {@link PlatformCatalog}. */
@Service
@Transactional
public class PlatformService {

    private final ProductService products;
    private final PlatformRepository platforms;
    private final PlatformCatalog catalog;
    private final EnvironmentCatalog environments;
    private final SystemRepository systems;
    private final AttributeSupport attributes;
    private final JsonSupport json;
    private final DtoMapper mapper;

    public PlatformService(ProductService products, PlatformRepository platforms, PlatformCatalog catalog,
                           EnvironmentCatalog environments, SystemRepository systems, AttributeSupport attributes,
                           JsonSupport json, DtoMapper mapper) {
        this.products = products;
        this.platforms = platforms;
        this.catalog = catalog;
        this.environments = environments;
        this.systems = systems;
        this.attributes = attributes;
        this.json = json;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<PlatformDto> list(Long productId) {
        products.require(productId);
        return catalog.list(productId).stream().map(mapper::toDto).toList();
    }

    @Transactional(readOnly = true)
    public PlatformDto get(Long productId, Long id) {
        return mapper.toDto(require(productId, id));
    }

    @Transactional(readOnly = true)
    public Platform require(Long productId, Long id) {
        products.require(productId);
        return catalog.find(productId, id).orElseThrow(() -> ResourceNotFoundException.of("Platform", id));
    }

    public PlatformDto create(Long productId, PlatformRequest request) {
        products.require(productId);
        String name = requireName(request);
        if (platforms.existsByProductIdAndNameIgnoreCase(productId, name)) {
            throw new ConflictException("A platform named '" + name + "' already exists");
        }
        Platform platform = new Platform();
        platform.setProductId(productId);
        apply(platform, name, request);
        return mapper.toDto(platforms.save(platform));
    }

    /** Creates the platform when it does not exist yet; used by the importers. */
    public Platform findOrCreate(Long productId, String name, DeploymentModel model) {
        return catalog.findByName(productId, name).orElseGet(() -> {
            Platform platform = new Platform();
            platform.setProductId(productId);
            platform.setName(name);
            platform.setDeploymentModel(model.value());
            return platforms.save(platform);
        });
    }

    public PlatformDto update(Long productId, Long id, PlatformRequest request) {
        Platform platform = require(productId, id);
        String name = requireName(request);
        if (platforms.existsByProductIdAndNameIgnoreCaseAndIdNot(productId, name, id)) {
            throw new ConflictException("A platform named '" + name + "' already exists");
        }
        apply(platform, name, request);
        return mapper.toDto(platforms.save(platform));
    }

    public void delete(Long productId, Long id) {
        Platform platform = require(productId, id);
        List<String> using = systems.findByPlatformId(id).stream().map(SystemEntity::getName).toList();
        if (!using.isEmpty()) {
            throw new ConflictException("Platform '" + platform.getName() + "' is used by " + using.size()
                    + " system(s): " + String.join(", ", using) + ". Move or delete them first.", using);
        }
        platforms.delete(platform);
    }

    private static String requireName(PlatformRequest request) {
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Platform name must not be blank");
        }
        return name;
    }

    private void apply(Platform platform, String name, PlatformRequest request) {
        Long productId = platform.getProductId();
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
                environments.find(productId, envId).orElseThrow(
                        () -> new BadRequestException("Environment " + envId + " does not belong to this product"));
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
        platform.setAttributes(attributes.store(attributes.normalize(productId, request.attributes(), locationNames)));
        platform.setDashboards(attributes.store(
                attributes.normalizeDashboards(productId, request.dashboards(), locationNames)));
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
