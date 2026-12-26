package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "products")
public class Product extends BaseEntity {

    @Column(name = "organization_id")
    private Long organizationId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "default_environment_id")
    private Long defaultEnvironmentId;

    @Column(name = "default_tool_id")
    private Long defaultToolId;

    @Column(name = "investigation_mode_default", nullable = false)
    /** A new product starts in AI Assisted (the MVP mode); rows that predate it keep what they have. */
    private String investigationModeDefault = "ai_assisted";

    @Column(name = "setup_completed", nullable = false)
    private boolean setupCompleted;

    @Column(name = "setup_state")
    private String setupState;

    private String attributes;

    private String dashboards;

    private String metadata;
}
