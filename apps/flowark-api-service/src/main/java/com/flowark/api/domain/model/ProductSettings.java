package com.flowark.api.domain.model;

import com.flowark.model.enums.ThemeMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Entity
@Table(name = "product_settings")
public class ProductSettings extends BaseEntity {

    @Column(name = "product_id", nullable = false)
    private Long productId;

    private String teams;

    @Column(name = "team_emails")
    private String teamEmails;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ThemeMode theme = ThemeMode.SYSTEM;

    @Column(name = "pii_masking_enabled", nullable = false)
    private boolean piiMaskingEnabled = true;

    @Column(name = "pii_patterns")
    private String piiPatterns;

    @Column(name = "connector_config")
    private String connectorConfig;

    @Column(name = "ai_provider", nullable = false)
    private String aiProvider = "none";

    @Column(name = "ai_model")
    private String aiModel;

    @Column(name = "ai_api_key_encrypted")
    private String aiApiKeyEncrypted;

    @Column(name = "data_retention_days", nullable = false)
    private int dataRetentionDays = 90;

    @Column(name = "canvas_edge_style", nullable = false)
    private String canvasEdgeStyle = "bezier";

    @Column(name = "canvas_arrow_size", nullable = false)
    private String canvasArrowSize = "md";

    @Column(name = "canvas_layout", nullable = false)
    private String canvasLayout = "horizontal";
}
