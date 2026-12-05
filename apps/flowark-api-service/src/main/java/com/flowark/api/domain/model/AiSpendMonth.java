package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** One running spend total per organization and month. */
@Getter
@Setter
@Entity
@Table(name = "ai_spend_months")
public class AiSpendMonth extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    /** Calendar month, UTC, yyyy-MM. */
    @Column(name = "period", nullable = false)
    private String month;

    /** Running total of the month. The only AI usage Flowark keeps: nothing per investigation. */
    @Column(nullable = false)
    private BigDecimal total = BigDecimal.ZERO;
}
