package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A product uses a shared organization platform; the row may carry the product's own attribute entries for it. */
@Getter
@Setter
@Entity
@Table(name = "product_platforms")
public class ProductPlatform extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "platform_id", nullable = false)
    private Long platformId;

    /** JSON attribute entries that override the platform's for this product only. */
    private String attributes;
}
