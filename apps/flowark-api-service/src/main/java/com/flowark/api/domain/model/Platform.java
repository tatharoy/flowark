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

    @Column(name = "product_id", nullable = false)
    private Long productId;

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
