package com.flowark.api.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** How Flowark reads one tool of an organization. {@code secretRef} is a reference into the secret store, never a secret. */
@Getter
@Setter
@Entity
@Table(name = "ai_connectors")
public class AiConnector extends BaseEntity {

    @Column(name = "organization_id", nullable = false)
    private Long organizationId;

    @Column(name = "tool_id", nullable = false)
    private Long toolId;

    /** cli or mcp. */
    @Column(nullable = false)
    private String transport;

    /** JSON list of the read operations. */
    @Column(nullable = false)
    private String capabilities;

    @Column(name = "max_concurrent")
    private Integer maxConcurrent;

    @Column(name = "rate_limit_per_minute")
    private Integer rateLimitPerMinute;

    @Column(name = "cli_version")
    private String cliVersion;

    @Column(name = "mcp_url")
    private String mcpUrl;

    @Column(name = "secret_ref", nullable = false)
    private String secretRef;
}
