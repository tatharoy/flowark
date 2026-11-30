package com.flowark.api.domain.model;

import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "workflows")
public class Workflow extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(name = "entry_system_id", nullable = false)
    private Long entrySystemId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false)
    private EntryType entryType = EntryType.HTTP;

    /** Only http entry points have a method. */
    @Enumerated(EnumType.STRING)
    @Column(name = "entry_method")
    private HttpMethod entryMethod;

    @Column(name = "entry_endpoint", nullable = false)
    private String entryEndpoint;

    private String topology;

    private String attributes;

    private String dashboards;

    private String metadata;

    @Column(name = "is_favorite", nullable = false)
    private boolean favorite;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "workflow_tags", joinColumns = @JoinColumn(name = "workflow_id"))
    @Column(name = "tag", length = 50)
    private Set<String> tags = new LinkedHashSet<>();

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("sortOrder ASC")
    private List<WorkflowSystem> systems = new ArrayList<>();

    @OneToMany(mappedBy = "workflow", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @OrderBy("id ASC")
    private List<Connection> connections = new ArrayList<>();
}
