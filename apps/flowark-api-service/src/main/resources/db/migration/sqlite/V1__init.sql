CREATE TABLE products (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name VARCHAR(255) NOT NULL UNIQUE,
    description VARCHAR(2000),
    default_environment_id BIGINT,
    primary_tool_id BIGINT,
    investigation_mode_default VARCHAR(20) NOT NULL DEFAULT 'links_only',
    setup_completed BOOLEAN NOT NULL DEFAULT FALSE,
    setup_state TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL
);

CREATE TABLE environments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    label VARCHAR(255),
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_environments_product_name UNIQUE (product_id, name),
    CONSTRAINT fk_environments_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE
);

CREATE TABLE tools (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    category VARCHAR(50) NOT NULL,
    vendor VARCHAR(50) NOT NULL,
    icon VARCHAR(100),
    default_identifier_field VARCHAR(255),
    default_log_index VARCHAR(255),
    search_url_template VARCHAR(2000),
    variables TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_tools_product_name UNIQUE (product_id, name),
    CONSTRAINT fk_tools_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE
);

CREATE TABLE tool_environments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    tool_id BIGINT NOT NULL,
    environment_id BIGINT NOT NULL,
    base_url VARCHAR(1000) NOT NULL,
    CONSTRAINT uq_tool_environments UNIQUE (tool_id, environment_id),
    CONSTRAINT fk_tool_environments_tool FOREIGN KEY (tool_id) REFERENCES tools (id) ON DELETE CASCADE,
    CONSTRAINT fk_tool_environments_env FOREIGN KEY (environment_id) REFERENCES environments (id) ON DELETE CASCADE
);

CREATE TABLE systems (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(2000),
    type VARCHAR(50) NOT NULL,
    framework VARCHAR(100),
    platform VARCHAR(100),
    team VARCHAR(255),
    tool_id BIGINT,
    log_index VARCHAR(255),
    identifier_field VARCHAR(255),
    repository_url VARCHAR(1000),
    icon VARCHAR(100),
    metadata TEXT,
    boundary VARCHAR(20) NOT NULL DEFAULT 'internal',
    external_info TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_systems_product_name UNIQUE (product_id, name),
    CONSTRAINT fk_systems_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE,
    CONSTRAINT fk_systems_tool FOREIGN KEY (tool_id) REFERENCES tools (id)
);

CREATE TABLE system_environments (
    system_id BIGINT NOT NULL,
    environment_id BIGINT NOT NULL,
    PRIMARY KEY (system_id, environment_id),
    CONSTRAINT fk_system_environments_system FOREIGN KEY (system_id) REFERENCES systems (id) ON DELETE CASCADE,
    CONSTRAINT fk_system_environments_env FOREIGN KEY (environment_id) REFERENCES environments (id)
);

CREATE TABLE workflows (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(2000),
    entry_system_id BIGINT NOT NULL,
    entry_method VARCHAR(10) NOT NULL,
    entry_endpoint VARCHAR(1000) NOT NULL,
    topology TEXT,
    is_favorite BOOLEAN NOT NULL DEFAULT FALSE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_workflows_product_name UNIQUE (product_id, name),
    CONSTRAINT fk_workflows_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE,
    CONSTRAINT fk_workflows_entry_system FOREIGN KEY (entry_system_id) REFERENCES systems (id)
);

CREATE TABLE workflow_systems (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    workflow_id BIGINT NOT NULL,
    system_id BIGINT NOT NULL,
    sort_order INT NOT NULL DEFAULT 0,
    CONSTRAINT uq_workflow_systems UNIQUE (workflow_id, system_id),
    CONSTRAINT fk_workflow_systems_workflow FOREIGN KEY (workflow_id) REFERENCES workflows (id) ON DELETE CASCADE,
    CONSTRAINT fk_workflow_systems_system FOREIGN KEY (system_id) REFERENCES systems (id)
);

CREATE TABLE workflow_tags (
    workflow_id BIGINT NOT NULL,
    tag VARCHAR(50) NOT NULL,
    PRIMARY KEY (workflow_id, tag),
    CONSTRAINT fk_workflow_tags_workflow FOREIGN KEY (workflow_id) REFERENCES workflows (id) ON DELETE CASCADE
);

CREATE TABLE connections (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    workflow_id BIGINT NOT NULL,
    from_system_id BIGINT NOT NULL,
    to_system_id BIGINT NOT NULL,
    protocol VARCHAR(50) NOT NULL,
    mode VARCHAR(20) NOT NULL DEFAULT 'sync',
    label VARCHAR(255),
    request TEXT,
    response TEXT,
    correlation_mapping TEXT,
    log_hints TEXT,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_connections UNIQUE (workflow_id, from_system_id, to_system_id, protocol),
    CONSTRAINT fk_connections_workflow FOREIGN KEY (workflow_id) REFERENCES workflows (id) ON DELETE CASCADE,
    CONSTRAINT fk_connections_from FOREIGN KEY (from_system_id) REFERENCES systems (id),
    CONSTRAINT fk_connections_to FOREIGN KEY (to_system_id) REFERENCES systems (id)
);

CREATE TABLE dashboard_links (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    system_id BIGINT NOT NULL,
    environment_id BIGINT NOT NULL,
    workflow_id BIGINT,
    tool_id BIGINT,
    name VARCHAR(255) NOT NULL,
    url VARCHAR(2000) NOT NULL,
    description VARCHAR(2000),
    sort_order INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_dashboard_links_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE,
    CONSTRAINT fk_dashboard_links_system FOREIGN KEY (system_id) REFERENCES systems (id) ON DELETE CASCADE,
    CONSTRAINT fk_dashboard_links_env FOREIGN KEY (environment_id) REFERENCES environments (id),
    CONSTRAINT fk_dashboard_links_workflow FOREIGN KEY (workflow_id) REFERENCES workflows (id) ON DELETE SET NULL,
    CONSTRAINT fk_dashboard_links_tool FOREIGN KEY (tool_id) REFERENCES tools (id)
);

CREATE TABLE product_settings (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL UNIQUE,
    teams TEXT,
    theme VARCHAR(20) NOT NULL DEFAULT 'system',
    pii_masking_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    pii_patterns TEXT,
    connector_config TEXT,
    ai_provider VARCHAR(50) NOT NULL DEFAULT 'none',
    ai_model VARCHAR(100),
    ai_api_key_encrypted VARCHAR(2000),
    data_retention_days INT NOT NULL DEFAULT 90,
    canvas_edge_style VARCHAR(20) NOT NULL DEFAULT 'bezier',
    canvas_arrow_size VARCHAR(10) NOT NULL DEFAULT 'md',
    canvas_layout VARCHAR(20) NOT NULL DEFAULT 'horizontal',
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_product_settings_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE
);

CREATE INDEX idx_systems_name ON systems (name);
CREATE INDEX idx_systems_type ON systems (type);
CREATE INDEX idx_systems_tool ON systems (tool_id);
CREATE INDEX idx_workflows_entry ON workflows (entry_method, entry_endpoint);
CREATE INDEX idx_workflows_favorite ON workflows (is_favorite);
CREATE INDEX idx_dashboard_links_system_env ON dashboard_links (system_id, environment_id);
CREATE INDEX idx_dashboard_links_workflow ON dashboard_links (workflow_id);
