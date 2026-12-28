-- Baseline: the whole schema as of version 13, for a database that has never had Flowark's earlier migrations.
-- Generated from the schema of the other databases by BaselineMigrationIT; do not edit by hand.

-- schema
CREATE TABLE `organizations` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(255) NOT NULL,
  `description` VARCHAR(2000),
  `metadata` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `ai_settings` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `organization_id` BIGINT NOT NULL,
  `time_seconds` INT NOT NULL,
  `max_reads` INT NOT NULL,
  `monthly_cap` DECIMAL(14, 2),
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `ai_spend_months` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `organization_id` BIGINT NOT NULL,
  `period` VARCHAR(7) NOT NULL,
  `total` DECIMAL(14, 6) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`, `period`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `environments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(100) NOT NULL,
  `label` VARCHAR(255),
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `multi_region` TINYINT(1) NOT NULL,
  `attributes` LONGTEXT,
  `metadata` LONGTEXT,
  `organization_id` BIGINT NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`, `name`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `products` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(255) NOT NULL,
  `description` VARCHAR(2000),
  `default_environment_id` BIGINT,
  `default_tool_id` BIGINT,
  `investigation_mode_default` VARCHAR(20) NOT NULL,
  `setup_completed` TINYINT(1) NOT NULL,
  `setup_state` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `attributes` LONGTEXT,
  `dashboards` LONGTEXT,
  `metadata` LONGTEXT,
  `organization_id` BIGINT,
  PRIMARY KEY (`id`),
  UNIQUE (`name`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_products_organization` ON `products` (`organization_id`);

CREATE TABLE `tools` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(100) NOT NULL,
  `category` VARCHAR(50) NOT NULL,
  `vendor` VARCHAR(50) NOT NULL,
  `icon` VARCHAR(100),
  `search_url_template` VARCHAR(2000),
  `variables` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `attributes` LONGTEXT,
  `metadata` LONGTEXT,
  `base_url` VARCHAR(1000),
  `links` VARCHAR(1000),
  `organization_id` BIGINT NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`, `name`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `ai_environment_switches` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `organization_id` BIGINT NOT NULL,
  `environment_id` BIGINT NOT NULL,
  `enabled` TINYINT(1) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`, `environment_id`),
  FOREIGN KEY (`environment_id`) REFERENCES `environments` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `platforms` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(255) NOT NULL,
  `description` VARCHAR(2000),
  `deployment_model` VARCHAR(20) NOT NULL,
  `provider` VARCHAR(20),
  `type` VARCHAR(30),
  `locations` LONGTEXT,
  `environments` LONGTEXT,
  `attributes` LONGTEXT,
  `dashboards` LONGTEXT,
  `metadata` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `organization_id` BIGINT NOT NULL,
  `owner_product_id` BIGINT,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`, `name`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`),
  FOREIGN KEY (`owner_product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_platforms_owner` ON `platforms` (`owner_product_id`);

CREATE TABLE `product_environments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `environment_id` BIGINT NOT NULL,
  `attributes` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`, `environment_id`),
  FOREIGN KEY (`environment_id`) REFERENCES `environments` (`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_product_environments_env` ON `product_environments` (`environment_id`);

CREATE TABLE `product_settings` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `teams` LONGTEXT,
  `theme` VARCHAR(20) NOT NULL,
  `pii_masking_enabled` TINYINT(1) NOT NULL,
  `pii_patterns` LONGTEXT,
  `connector_config` LONGTEXT,
  `ai_provider` VARCHAR(50) NOT NULL,
  `ai_model` VARCHAR(100),
  `ai_api_key_encrypted` VARCHAR(2000),
  `data_retention_days` INT NOT NULL,
  `canvas_edge_style` VARCHAR(20) NOT NULL,
  `canvas_arrow_size` VARCHAR(10) NOT NULL,
  `canvas_layout` VARCHAR(20) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `team_emails` LONGTEXT,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `prompts` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `prompt_key` VARCHAR(80) NOT NULL,
  `name` VARCHAR(80),
  `text` LONGTEXT,
  `query` LONGTEXT,
  `query_tool` VARCHAR(40),
  `previous_query` LONGTEXT,
  `is_favorite` TINYINT(1) NOT NULL,
  `version` BIGINT NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`, `prompt_key`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `ai_connectors` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `organization_id` BIGINT NOT NULL,
  `tool_id` BIGINT NOT NULL,
  `transport` VARCHAR(10) NOT NULL,
  `capabilities` VARCHAR(2000) NOT NULL,
  `max_concurrent` INT,
  `rate_limit_per_minute` INT,
  `cli_version` VARCHAR(50),
  `mcp_url` VARCHAR(2000),
  `secret_ref` VARCHAR(1000) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`organization_id`, `tool_id`),
  FOREIGN KEY (`organization_id`) REFERENCES `organizations` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`tool_id`) REFERENCES `tools` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `product_tools` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `tool_id` BIGINT NOT NULL,
  `attributes` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`, `tool_id`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`tool_id`) REFERENCES `tools` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_product_tools_tool` ON `product_tools` (`tool_id`);

CREATE TABLE `tool_environments` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `tool_id` BIGINT NOT NULL,
  `environment_id` BIGINT NOT NULL,
  `base_url` VARCHAR(1000) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`tool_id`, `environment_id`),
  FOREIGN KEY (`environment_id`) REFERENCES `environments` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`tool_id`) REFERENCES `tools` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `product_platforms` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `platform_id` BIGINT NOT NULL,
  `attributes` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`, `platform_id`),
  FOREIGN KEY (`platform_id`) REFERENCES `platforms` (`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_product_platforms_platform` ON `product_platforms` (`platform_id`);

CREATE TABLE `systems` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `description` VARCHAR(2000),
  `type` VARCHAR(50) NOT NULL,
  `framework` VARCHAR(100),
  `platform` VARCHAR(100),
  `team` VARCHAR(255),
  `tool_id` BIGINT,
  `log_index` VARCHAR(255),
  `identifier_field` VARCHAR(255),
  `repository_url` VARCHAR(1000),
  `icon` VARCHAR(100),
  `metadata` LONGTEXT,
  `boundary` VARCHAR(20) NOT NULL,
  `external_info` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `platform_id` BIGINT,
  `attributes` LONGTEXT,
  `dashboards` LONGTEXT,
  `environments` LONGTEXT,
  `excluded_tool_ids` LONGTEXT,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`, `name`),
  FOREIGN KEY (`platform_id`) REFERENCES `platforms` (`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`tool_id`) REFERENCES `tools` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_systems_name` ON `systems` (`name`);
CREATE INDEX `idx_systems_platform` ON `systems` (`platform_id`);
CREATE INDEX `idx_systems_tool` ON `systems` (`tool_id`);
CREATE INDEX `idx_systems_type` ON `systems` (`type`);

CREATE TABLE `system_environments` (
  `system_id` BIGINT NOT NULL,
  `environment_id` BIGINT NOT NULL,
  PRIMARY KEY (`system_id`, `environment_id`),
  FOREIGN KEY (`environment_id`) REFERENCES `environments` (`id`),
  FOREIGN KEY (`system_id`) REFERENCES `systems` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `workflows` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `description` VARCHAR(2000),
  `entry_system_id` BIGINT NOT NULL,
  `entry_method` VARCHAR(10),
  `entry_endpoint` VARCHAR(1000) NOT NULL,
  `topology` LONGTEXT,
  `is_favorite` TINYINT(1) NOT NULL,
  `is_active` TINYINT(1) NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  `attributes` LONGTEXT,
  `dashboards` LONGTEXT,
  `metadata` LONGTEXT,
  `entry_type` VARCHAR(30) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`product_id`, `name`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`entry_system_id`) REFERENCES `systems` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_workflows_entry` ON `workflows` (`entry_method`, `entry_endpoint`(191));
CREATE INDEX `idx_workflows_favorite` ON `workflows` (`is_favorite`);

CREATE TABLE `connections` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `workflow_id` BIGINT NOT NULL,
  `from_system_id` BIGINT NOT NULL,
  `to_system_id` BIGINT NOT NULL,
  `protocol` VARCHAR(50) NOT NULL,
  `mode` VARCHAR(20) NOT NULL,
  `label` VARCHAR(255),
  `request` LONGTEXT,
  `response` LONGTEXT,
  `correlation_mapping` LONGTEXT,
  `log_hints` LONGTEXT,
  `created_at` DATETIME(6) NOT NULL,
  `environments` LONGTEXT,
  PRIMARY KEY (`id`),
  UNIQUE (`workflow_id`, `from_system_id`, `to_system_id`, `protocol`, `label`),
  FOREIGN KEY (`from_system_id`) REFERENCES `systems` (`id`),
  FOREIGN KEY (`to_system_id`) REFERENCES `systems` (`id`),
  FOREIGN KEY (`workflow_id`) REFERENCES `workflows` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `dashboard_links` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `product_id` BIGINT NOT NULL,
  `system_id` BIGINT NOT NULL,
  `environment_id` BIGINT NOT NULL,
  `workflow_id` BIGINT,
  `tool_id` BIGINT,
  `name` VARCHAR(255) NOT NULL,
  `url` VARCHAR(2000) NOT NULL,
  `description` VARCHAR(2000),
  `sort_order` INT NOT NULL,
  `created_at` DATETIME(6) NOT NULL,
  `updated_at` DATETIME(6) NOT NULL,
  PRIMARY KEY (`id`),
  FOREIGN KEY (`environment_id`) REFERENCES `environments` (`id`),
  FOREIGN KEY (`product_id`) REFERENCES `products` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`system_id`) REFERENCES `systems` (`id`) ON DELETE CASCADE,
  FOREIGN KEY (`tool_id`) REFERENCES `tools` (`id`),
  FOREIGN KEY (`workflow_id`) REFERENCES `workflows` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE INDEX `idx_dashboard_links_system_env` ON `dashboard_links` (`system_id`, `environment_id`);
CREATE INDEX `idx_dashboard_links_workflow` ON `dashboard_links` (`workflow_id`);

CREATE TABLE `workflow_systems` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `workflow_id` BIGINT NOT NULL,
  `system_id` BIGINT NOT NULL,
  `sort_order` INT NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE (`workflow_id`, `system_id`),
  FOREIGN KEY (`system_id`) REFERENCES `systems` (`id`),
  FOREIGN KEY (`workflow_id`) REFERENCES `workflows` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE `workflow_tags` (
  `workflow_id` BIGINT NOT NULL,
  `tag` VARCHAR(50) NOT NULL,
  PRIMARY KEY (`workflow_id`, `tag`),
  FOREIGN KEY (`workflow_id`) REFERENCES `workflows` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

