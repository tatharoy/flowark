-- Environments are listed in creation order, so they no longer need a sort order.
ALTER TABLE environments DROP COLUMN sort_order;

-- The identifier field and log index belong to each system, not to the tool.
ALTER TABLE tools DROP COLUMN default_identifier_field;
ALTER TABLE tools DROP COLUMN default_log_index;
