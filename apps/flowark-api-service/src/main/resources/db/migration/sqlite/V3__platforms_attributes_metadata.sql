-- Product definition model: platforms, typed attribute entries, embedded dashboards and free-form metadata.
-- Additive: columns replaced by the new model (systems.tool_id, platform, team...) stay in place, unused,
-- because SQLite cannot drop foreign-key columns. The data is carried over by the Java migration V4.

CREATE TABLE platforms (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    product_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(2000),
    deployment_model VARCHAR(20) NOT NULL,
    provider VARCHAR(20),
    type VARCHAR(30),
    locations TEXT,
    environments TEXT,
    attributes TEXT,
    dashboards TEXT,
    metadata TEXT,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_platforms_product_name UNIQUE (product_id, name),
    CONSTRAINT fk_platforms_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE
);

ALTER TABLE products RENAME COLUMN primary_tool_id TO default_tool_id;
ALTER TABLE products ADD COLUMN attributes TEXT;
ALTER TABLE products ADD COLUMN dashboards TEXT;
ALTER TABLE products ADD COLUMN metadata TEXT;

ALTER TABLE environments ADD COLUMN multi_region BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE environments ADD COLUMN attributes TEXT;
ALTER TABLE environments ADD COLUMN metadata TEXT;

ALTER TABLE tools ADD COLUMN attributes TEXT;
ALTER TABLE tools ADD COLUMN metadata TEXT;

ALTER TABLE systems ADD COLUMN platform_id BIGINT REFERENCES platforms (id);
ALTER TABLE systems ADD COLUMN attributes TEXT;
ALTER TABLE systems ADD COLUMN dashboards TEXT;

ALTER TABLE workflows ADD COLUMN attributes TEXT;
ALTER TABLE workflows ADD COLUMN dashboards TEXT;
ALTER TABLE workflows ADD COLUMN metadata TEXT;

CREATE INDEX idx_systems_platform ON systems (platform_id);
