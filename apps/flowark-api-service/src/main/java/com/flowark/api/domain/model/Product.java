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

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "default_environment_id")
    private Long defaultEnvironmentId;

    @Column(name = "primary_tool_id")
    private Long primaryToolId;

    @Column(name = "investigation_mode_default", nullable = false)
    private String investigationModeDefault = "links_only";

    @Column(name = "setup_completed", nullable = false)
    private boolean setupCompleted;

    @Column(name = "setup_state")
    private String setupState;
}
