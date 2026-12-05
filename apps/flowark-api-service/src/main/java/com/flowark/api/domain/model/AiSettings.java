package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** Limits of one investigation and the monthly spend cap of an organization (Settings → AI model). */
@Getter
@Setter
@Entity
@Table(name = "ai_settings")
public class AiSettings extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(name = "time_seconds", nullable = false)
    private int timeSeconds = 60;

    @Column(name = "max_reads", nullable = false)
    private int maxReads = 40;

    /** Cap per month; null means no cap. */
    @Column(name = "monthly_cap")
    private BigDecimal monthlyCap;
}
