package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.domain.model.Organization;
import com.flowark.api.domain.repository.OrganizationRepository;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.migration.OrganizationDataMigration;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.api.web.mapper.DtoMapper;
import com.flowark.model.organization.OrganizationDto;
import com.flowark.model.organization.OrganizationRequest;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Organizations: the owners of the environments and tools that their products share. */
@Slf4j
@Service
@Transactional
public class OrganizationService {

    private final OrganizationRepository organizations;
    private final ProductRepository products;
    private final EnvironmentCatalog environments;
    private final ToolCatalog tools;
    private final DtoMapper mapper;

    public OrganizationService(OrganizationRepository organizations, ProductRepository products,
                               EnvironmentCatalog environments, ToolCatalog tools, DtoMapper mapper) {
        this.organizations = organizations;
        this.products = products;
        this.environments = environments;
        this.tools = tools;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public Organization require(Long id) {
        return organizations.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Organization", id));
    }

    @Transactional(readOnly = true)
    public List<OrganizationDto> list() {
        return organizations.findAll(Sort.by("name")).stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public OrganizationDto get(Long id) {
        return toDto(require(id));
    }

    public OrganizationDto create(OrganizationRequest request) {
        String name = requireName(request);
        if (organizations.existsByNameIgnoreCase(name)) {
            throw new ConflictException("An organization named '" + name + "' already exists");
        }
        Organization organization = new Organization();
        apply(organization, name, request);
        return toDto(organizations.save(organization));
    }

    public OrganizationDto update(Long id, OrganizationRequest request) {
        Organization organization = require(id);
        String name = requireName(request);
        if (organizations.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException("An organization named '" + name + "' already exists");
        }
        apply(organization, name, request);
        return toDto(organizations.save(organization));
    }

    /** Refused while the organization has products, environments or tools; remove them first. */
    public void delete(Long id) {
        Organization organization = require(id);
        long productCount = products.countByOrganizationId(id);
        if (productCount > 0) {
            log.debug("organization {} cannot be deleted: {} product(s) remain", id, productCount);
            throw new ConflictException("Organization '" + organization.getName() + "' still has products; delete or "
                    + "remove them first");
        }
        if (!environments.listInOrganization(id).isEmpty() || !tools.listInOrganization(id).isEmpty()) {
            log.debug("organization {} cannot be deleted: environments or tools remain", id);
            throw new ConflictException("Organization '" + organization.getName() + "' still has environments or "
                    + "tools; delete them first");
        }
        organizations.delete(organization);
    }

    /**
     * The organization a new product joins: the one asked for, else the only one, else a new "Default organization"
     * when there is none yet.
     *
     * @throws BadRequestException when several organizations exist and none was named
     */
    public Organization forNewProduct(Long requested) {
        if (requested != null) {
            return require(requested);
        }
        List<Organization> all = organizations.findAll(Sort.by("id"));
        if (all.size() > 1) {
            throw new BadRequestException("organizationId is required: there are " + all.size() + " organizations");
        }
        if (all.size() == 1) {
            return all.get(0);
        }
        Organization created = new Organization();
        created.setName(OrganizationDataMigration.DEFAULT_ORGANIZATION);
        Organization saved = organizations.save(created);
        log.info("no organization existed: created '{}' (id {}) for the new product", saved.getName(), saved.getId());
        return saved;
    }

    private OrganizationDto toDto(Organization o) {
        return new OrganizationDto(o.getId(), o.getName(), o.getDescription(), mapper.metadata(o.getMetadata()),
                (int) products.countByOrganizationId(o.getId()), environments.listInOrganization(o.getId()).size(),
                tools.listInOrganization(o.getId()).size(), DtoMapper.instant(o.getCreatedAt()),
                DtoMapper.instant(o.getUpdatedAt()));
    }

    private static String requireName(OrganizationRequest request) {
        String name = TextSanitizer.clean(request.name());
        if (name == null) {
            throw new BadRequestException("Organization name must not be blank");
        }
        return name;
    }

    private void apply(Organization organization, String name, OrganizationRequest request) {
        organization.setName(name);
        organization.setDescription(TextSanitizer.clean(request.description()));
        organization.setMetadata(mapper.writeMetadata(request.metadata()));
    }
}
