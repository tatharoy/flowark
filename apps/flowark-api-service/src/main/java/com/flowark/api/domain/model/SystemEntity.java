package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "systems")
public class SystemEntity extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "platform_id")
    private Long platformId;

    /** Coarse lowercase category: application, database, messaging... */
    @Column(nullable = false)
    private String type;

    private String attributes;

    private String dashboards;

    private String metadata;

    /** JSON list of environment ids the system is limited to; empty means the same as its platform. */
    private String environments;

    /** JSON list of tool ids that never apply to this system. */
    @Column(name = "excluded_tool_ids")
    private String excludedToolIds;
}
