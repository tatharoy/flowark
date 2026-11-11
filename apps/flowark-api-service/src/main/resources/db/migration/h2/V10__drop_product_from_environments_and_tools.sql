-- Environments and tools now belong to an organization only (data moved by V9).
ALTER TABLE environments DROP CONSTRAINT fk_environments_product;
ALTER TABLE environments DROP CONSTRAINT uq_environments_product_name;
ALTER TABLE environments DROP COLUMN product_id;
ALTER TABLE environments ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE environments ADD CONSTRAINT uq_environments_organization_name UNIQUE (organization_id, name);
ALTER TABLE environments ADD CONSTRAINT fk_environments_organization FOREIGN KEY (organization_id)
    REFERENCES organizations (id);

ALTER TABLE tools DROP CONSTRAINT fk_tools_product;
ALTER TABLE tools DROP CONSTRAINT uq_tools_product_name;
ALTER TABLE tools DROP COLUMN product_id;
ALTER TABLE tools ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE tools ADD CONSTRAINT uq_tools_organization_name UNIQUE (organization_id, name);
ALTER TABLE tools ADD CONSTRAINT fk_tools_organization FOREIGN KEY (organization_id) REFERENCES organizations (id);
