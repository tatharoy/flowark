-- Several calls between the same two systems (for example inserts into five tables) are allowed when their labels differ.
ALTER TABLE connections DROP CONSTRAINT uq_connections;
ALTER TABLE connections ADD CONSTRAINT uq_connections UNIQUE (workflow_id, from_system_id, to_system_id, protocol, label);

-- Contact e-mail per team (JSON object team -> e-mail).
ALTER TABLE product_settings ADD COLUMN team_emails VARCHAR(100000);
