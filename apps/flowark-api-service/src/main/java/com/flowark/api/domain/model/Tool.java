package com.flowark.api.domain.model;

import com.flowark.model.enums.ToolCategory;
import com.flowark.model.enums.ToolVendor;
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

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ToolCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ToolVendor vendor;

    private String icon;

    @Column(name = "default_identifier_field")
    private String defaultIdentifierField;

    @Column(name = "default_log_index")
    private String defaultLogIndex;

    @Column(name = "search_url_template")
    private String searchUrlTemplate;

    private String variables;

    @OneToMany(mappedBy = "tool", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    private List<ToolEnvironment> environments = new ArrayList<>();
}
