package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "dashboard_links")
public class DashboardLink extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "system_id", nullable = false)
    private Long systemId;

    @Column(name = "environment_id", nullable = false)
    private Long environmentId;

    @Column(name = "workflow_id")
    private Long workflowId;

    @Column(name = "tool_id")
    private Long toolId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String url;

    private String description;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;
}
