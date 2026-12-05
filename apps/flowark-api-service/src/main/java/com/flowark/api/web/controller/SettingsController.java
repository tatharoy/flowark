package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.SettingsService;
import com.flowark.api.support.LogText;
import com.flowark.model.settings.AdvancedSettings;
import com.flowark.model.settings.AnalysisSettings;
import com.flowark.model.settings.EssentialSettings;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/settings")
@Tag(name = "Settings")
public class SettingsController {

    private final SettingsService service;

    public SettingsController(SettingsService service) {
        this.service = service;
    }

    @GetMapping("/essential")
    @Operation(operationId = "getEssentialSettings", summary = "Get essential settings",
            description = "Tier 1, enough for a basic setup: product name, team list and UI theme. Environments "
                    + "are managed under `/environments`.")
    @Errors(404)
    public EssentialSettings essential(@PathVariable Long productId) {
        log.info("get essential settings of product {}", productId);
        EssentialSettings settings = service.essential(productId);
        log.debug("got essential settings of product {} ({} teams)", productId,
                settings.teams() == null ? 0 : settings.teams().size());
        return settings;
    }

    @PutMapping("/essential")
    @Operation(operationId = "updateEssentialSettings", summary = "Update essential settings",
            description = "Changing `productName` renames the product (must stay unique). Team names are cleaned "
                    + "and de-duplicated. Takes effect immediately.")
    @Errors({400, 404, 409})
    public EssentialSettings updateEssential(@PathVariable Long productId,
                                             @Valid @RequestBody EssentialSettings request) {
        log.info("update essential settings of product {} (name {}, {} teams)", productId,
                LogText.safe(request.productName()), request.teams() == null ? 0 : request.teams().size());
        EssentialSettings saved = service.updateEssential(productId, request);
        log.info("essential settings of product {} updated (name {})", productId, LogText.safe(saved.productName()));
        return saved;
    }

    @GetMapping("/analysis")
    @Operation(operationId = "getAnalysisSettings", summary = "Get analysis settings",
            description = "Tier 2: PII masking switch and patterns and free-form connector configuration. "
                    + "Prepared for later releases; the links-only investigation does not use them.")
    @Errors(404)
    public AnalysisSettings analysis(@PathVariable Long productId) {
        log.info("get analysis settings of product {}", productId);
        AnalysisSettings settings = service.analysis(productId);
        log.debug("got analysis settings of product {} (pii masking {}, {} patterns)", productId,
                settings.piiMaskingEnabled(), settings.piiPatterns() == null ? 0 : settings.piiPatterns().size());
        return settings;
    }

    @PutMapping("/analysis")
    @Operation(operationId = "updateAnalysisSettings", summary = "Update analysis settings",
            description = "Every PII pattern must be a valid regular expression (at most 50). Connector settings "
                    + "whose name ends in `url` must hold an http(s) URL. Invalid values are rejected and "
                    + "nothing is saved.")
    @Errors({400, 404})
    public AnalysisSettings updateAnalysis(@PathVariable Long productId,
                                           @Valid @RequestBody AnalysisSettings request) {
        log.info("update analysis settings of product {} (pii masking {}, {} patterns)", productId,
                request.piiMaskingEnabled(), request.piiPatterns() == null ? 0 : request.piiPatterns().size());
        AnalysisSettings saved = service.updateAnalysis(productId, request);
        log.info("analysis settings of product {} updated", productId);
        return saved;
    }

    @GetMapping("/advanced")
    @Operation(operationId = "getAdvancedSettings", summary = "Get advanced settings",
            description = "Tier 3: AI provider and model, data retention and canvas appearance. The API key is "
                    + "never returned; `aiApiKeySet` tells you whether one is stored.")
    @Errors(404)
    public AdvancedSettings advanced(@PathVariable Long productId) {
        log.info("get advanced settings of product {}", productId);
        AdvancedSettings settings = service.advanced(productId);
        log.debug("got advanced settings of product {} (ai provider {})", productId, settings.aiProvider());
        return settings;
    }

    @PutMapping("/advanced")
    @Operation(operationId = "updateAdvancedSettings", summary = "Update advanced settings",
            description = "Choosing an AI provider other than `none` requires an `aiApiKey` the first time (8 or "
                    + "more characters, no spaces). The key is stored encrypted; omit it later to keep the stored "
                    + "one. Selecting `none` removes the stored key and model. Flowark itself does not call an AI "
                    + "in this release.")
    @Errors({400, 404})
    public AdvancedSettings updateAdvanced(@PathVariable Long productId,
                                           @Valid @RequestBody AdvancedSettings request) {
        log.info("update advanced settings of product {} (ai provider {}, key sent {})", productId,
                LogText.safe(request.aiProvider()), request.aiApiKey() != null && !request.aiApiKey().isBlank());
        AdvancedSettings saved = service.updateAdvanced(productId, request);
        log.info("advanced settings of product {} updated (ai provider {})", productId,
                LogText.safe(saved.aiProvider()));
        return saved;
    }
}
