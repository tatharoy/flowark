package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.AiModelSettingsService;
import com.flowark.model.settings.AiModelSettings;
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

/** Settings → AI model of an organization (Flowark Admin). */
@Slf4j
@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/ai-model")
@Tag(name = "Settings")
public class AiModelSettingsController {

    private final AiModelSettingsService service;

    public AiModelSettingsController(AiModelSettingsService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "getAiModelSettings", summary = "Get Settings → AI model",
            description = "AI on or off per environment of the organization (off until switched on), the limits of one "
                    + "investigation (time in seconds, tool reads), the monthly spend cap and this month's running "
                    + "total. Models, turns, tokens, retries, prices and the logging level are not settings: they are "
                    + "agent-service configuration with tested defaults.")
    @Errors(404)
    public AiModelSettings get(@PathVariable Long organizationId) {
        log.info("get AI model settings of organization {}", organizationId);
        return service.get(organizationId);
    }

    @PutMapping
    @Operation(operationId = "updateAiModelSettings", summary = "Update Settings → AI model",
            description = "Sets the kill switch per environment, the limits per investigation and the monthly spend "
                    + "cap (leave it out for no cap). Takes effect on the next question, without a restart. "
                    + "`spentThisMonth`, `month` and the environment names in the body are ignored. Every environment "
                    + "id must belong to the organization (400 otherwise); environments not listed keep their switch.")
    @Errors({400, 404})
    public AiModelSettings update(@PathVariable Long organizationId, @Valid @RequestBody AiModelSettings request) {
        log.info("update AI model settings of organization {} (limits {} s / {} reads, cap set: {})", organizationId,
                request.limits().timeSeconds(), request.limits().reads(), request.monthlySpendCap() != null);
        AiModelSettings saved = service.update(organizationId, request);
        log.info("AI model settings of organization {} updated", organizationId);
        return saved;
    }
}
