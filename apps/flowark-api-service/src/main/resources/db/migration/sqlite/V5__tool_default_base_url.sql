-- A tool can have one default address used by every environment without its own entry.
ALTER TABLE tools ADD COLUMN base_url VARCHAR(1000);
