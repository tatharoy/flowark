package com.flowark.api.domain.model;

import com.flowark.model.enums.Boundary;
import com.flowark.model.enums.SystemType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.Table;
import java.util.LinkedHashSet;
import java.util.Set;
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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SystemType type;

    private String framework;

    private String platform;

    private String team;

    @Column(name = "tool_id")
    private Long toolId;

    @Column(name = "log_index")
    private String logIndex;

    @Column(name = "identifier_field")
    private String identifierField;

    @Column(name = "repository_url")
    private String repositoryUrl;

    private String icon;

    private String metadata;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Boundary boundary = Boundary.INTERNAL;

    @Column(name = "external_info")
    private String externalInfo;

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(name = "system_environments",
            joinColumns = @JoinColumn(name = "system_id"),
            inverseJoinColumns = @JoinColumn(name = "environment_id"))
    private Set<Environment> environments = new LinkedHashSet<>();
}
