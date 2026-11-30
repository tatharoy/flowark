-- Link kinds per tool entry, the environments a system or a call is limited to, and tools a system never uses.
ALTER TABLE tools ADD COLUMN links VARCHAR(1000);
ALTER TABLE systems ADD COLUMN environments TEXT;
ALTER TABLE systems ADD COLUMN excluded_tool_ids TEXT;
ALTER TABLE connections ADD COLUMN environments TEXT;
