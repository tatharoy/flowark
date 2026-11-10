-- Several calls between the same two systems are allowed when their labels differ. SQLite cannot change a
-- constraint in place, so the table is rebuilt.
CREATE TABLE connections_new (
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
    CONSTRAINT uq_connections UNIQUE (workflow_id, from_system_id, to_system_id, protocol, label),
    CONSTRAINT fk_connections_workflow FOREIGN KEY (workflow_id) REFERENCES workflows (id) ON DELETE CASCADE,
    CONSTRAINT fk_connections_from FOREIGN KEY (from_system_id) REFERENCES systems (id),
    CONSTRAINT fk_connections_to FOREIGN KEY (to_system_id) REFERENCES systems (id)
);
INSERT INTO connections_new (id, workflow_id, from_system_id, to_system_id, protocol, mode, label, request, response,
                             correlation_mapping, log_hints, created_at)
SELECT id, workflow_id, from_system_id, to_system_id, protocol, mode, label, request, response, correlation_mapping,
       log_hints, created_at FROM connections;
DROP TABLE connections;
ALTER TABLE connections_new RENAME TO connections;

-- Contact e-mail per team (JSON object team -> e-mail).
ALTER TABLE product_settings ADD COLUMN team_emails TEXT;
