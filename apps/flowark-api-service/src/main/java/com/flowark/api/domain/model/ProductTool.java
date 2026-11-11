package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A product uses an organization tool; the row may carry the product's own attribute entries for it. */
@Getter
@Setter
@Entity
@Table(name = "product_tools")
public class ProductTool extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "tool_id", nullable = false)
    private Long toolId;

    /** JSON attribute entries that override the organization's for this product only. */
    private String attributes;
}
