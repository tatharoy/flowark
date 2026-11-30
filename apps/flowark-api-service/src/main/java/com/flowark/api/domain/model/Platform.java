package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "platforms")
public class Platform extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    /** Set when the platform is private to one product; null for a platform shared by the organization. */
    @Column(name = "owner_product_id")
    private Long ownerProductId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "deployment_model", nullable = false)
    private String deploymentModel;

    private String provider;

    private String type;

    private String locations;

    private String environments;

    private String attributes;

    private String dashboards;

    private String metadata;
}
