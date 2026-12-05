-- Settings → AI model, per organization: the limits of one investigation, the monthly spend cap, AI on or off per
-- environment, and one running spend total per month. Nothing is stored about an individual investigation.
CREATE TABLE ai_settings (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    organization_id BIGINT NOT NULL UNIQUE,
    time_seconds INTEGER NOT NULL,
    max_reads INTEGER NOT NULL,
    monthly_cap DECIMAL(14,2),
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT fk_ai_settings_organization FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE CASCADE
);

CREATE TABLE ai_environment_switches (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    organization_id BIGINT NOT NULL,
    environment_id BIGINT NOT NULL,
    enabled BOOLEAN NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_ai_environment_switches UNIQUE (organization_id, environment_id),
    CONSTRAINT fk_ai_switch_organization FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE CASCADE,
    CONSTRAINT fk_ai_switch_environment FOREIGN KEY (environment_id) REFERENCES environments (id) ON DELETE CASCADE
);

CREATE TABLE ai_spend_months (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    organization_id BIGINT NOT NULL,
    period VARCHAR(7) NOT NULL,
    total DECIMAL(14,6) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL,
    CONSTRAINT uq_ai_spend_months UNIQUE (organization_id, period),
    CONSTRAINT fk_ai_spend_organization FOREIGN KEY (organization_id) REFERENCES organizations (id) ON DELETE CASCADE
);
