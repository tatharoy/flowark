-- Organizations own the environments and tools; each product belongs to one and chooses the ones it uses.
-- Additive step: the data is moved by the Java migration V9 and product_id is dropped by V10.
CREATE TABLE organizations (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name VARCHAR(255) NOT NULL UNIQUE,
    description VARCHAR(2000),
    metadata TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL
);

ALTER TABLE products ADD COLUMN organization_id BIGINT REFERENCES organizations (id);
ALTER TABLE environments ADD COLUMN organization_id BIGINT;
ALTER TABLE tools ADD COLUMN organization_id BIGINT;

CREATE TABLE product_environments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    environment_id BIGINT NOT NULL,
    attributes TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_product_environments UNIQUE (product_id, environment_id),
    CONSTRAINT fk_product_environments_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE,
    CONSTRAINT fk_product_environments_env FOREIGN KEY (environment_id) REFERENCES environments (id)
);

CREATE TABLE product_tools (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    tool_id BIGINT NOT NULL,
    attributes TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_product_tools UNIQUE (product_id, tool_id),
    CONSTRAINT fk_product_tools_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE,
    CONSTRAINT fk_product_tools_tool FOREIGN KEY (tool_id) REFERENCES tools (id)
);

CREATE INDEX idx_products_organization ON products (organization_id);
CREATE INDEX idx_product_environments_env ON product_environments (environment_id);
CREATE INDEX idx_product_tools_tool ON product_tools (tool_id);
