package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

/**
 * A saved prompt of a product, or what a product changed about a default one (whose empty name and text mean the
 * default's).
 */
@Getter
@Setter
@Entity
@Table(name = "prompts")
public class Prompt extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "prompt_key", nullable = false)
    private String promptKey;

    private String name;

    private String text;

    private String query;

    @Column(name = "query_tool")
    private String queryTool;

    @Column(name = "previous_query")
    private String previousQuery;

    @Column(name = "is_favorite", nullable = false)
    private boolean favorite;

    @Version
    private long version;
}
