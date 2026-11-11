package com.flowark.api.domain.model;

import com.flowark.model.enums.ToolCategory;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "tools")
public class Tool extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ToolCategory category;

    @Column(nullable = false)
    private String vendor;

    private String icon;

    @Column(name = "search_url_template")
    private String searchUrlTemplate;

    private String variables;

    private String attributes;

    private String metadata;

    @Column(name = "base_url")
    private String baseUrl;

    /** JSON list of link kinds; empty means the category default. */
    private String links;

    @OneToMany(mappedBy = "tool", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<ToolEnvironment> environments = new ArrayList<>();
}
