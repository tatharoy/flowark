-- How Flowark reads one tool of an organization (Settings -> Connectors): the vendor CLI or an MCP server, the read
-- operations allowed, limits, and a REFERENCE to the read-only credential in the secret store. Never the credential.
CREATE TABLE ai_connectors (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    organization_id BIGINT NOT NULL,
    tool_id BIGINT NOT NULL,
    transport VARCHAR(10) NOT NULL,
    capabilities TEXT NOT NULL,
    max_concurrent INTEGER,
    rate_limit_per_minute INTEGER,
    cli_version VARCHAR(50),
    mcp_url VARCHAR(2000),
    secret_ref VARCHAR(1000) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_ai_connectors UNIQUE (organization_id, tool_id),
    CONSTRAINT fk_ai_connectors_organization FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE CASCADE,
    CONSTRAINT fk_ai_connectors_tool FOREIGN KEY (tool_id) REFERENCES tools (id) ON DELETE CASCADE
);
