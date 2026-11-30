-- Entry points are not only HTTP: a workflow can start from a message, a schedule, an event, a file, a database
-- trigger... The type says which; the HTTP method is kept only for http entry points. Existing workflows are http.
ALTER TABLE workflows ADD COLUMN entry_type VARCHAR(30) DEFAULT 'HTTP' NOT NULL;
ALTER TABLE workflows ALTER COLUMN entry_method DROP NOT NULL;
