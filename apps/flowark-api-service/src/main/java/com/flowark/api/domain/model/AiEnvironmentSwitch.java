package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** Kill switch: whether AI may be used in one environment of an organization. */
@Getter
@Setter
@Entity
@Table(name = "ai_environment_switches")
public class AiEnvironmentSwitch extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(name = "environment_id", nullable = false)
    private Long environmentId;

    @Column(nullable = false)
    private boolean enabled;
}
