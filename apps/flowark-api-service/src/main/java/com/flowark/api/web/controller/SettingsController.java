package com.flowark.api.web.controller;

import com.flowark.api.service.SettingsService;
import com.flowark.model.settings.AdvancedSettings;
import com.flowark.model.settings.AnalysisSettings;
import com.flowark.model.settings.EssentialSettings;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products/{productId}/settings")
public class SettingsController {

    private final SettingsService service;

    public SettingsController(SettingsService service) {
        this.service = service;
    }

    @GetMapping("/essential")
    public EssentialSettings essential(@PathVariable Long productId) {
        return service.essential(productId);
    }

    @PutMapping("/essential")
    public EssentialSettings updateEssential(@PathVariable Long productId,
                                             @Valid @RequestBody EssentialSettings request) {
        return service.updateEssential(productId, request);
    }

    @GetMapping("/analysis")
    public AnalysisSettings analysis(@PathVariable Long productId) {
        return service.analysis(productId);
    }

    @PutMapping("/analysis")
    public AnalysisSettings updateAnalysis(@PathVariable Long productId,
                                           @Valid @RequestBody AnalysisSettings request) {
        return service.updateAnalysis(productId, request);
    }

    @GetMapping("/advanced")
    public AdvancedSettings advanced(@PathVariable Long productId) {
        return service.advanced(productId);
    }

    @PutMapping("/advanced")
    public AdvancedSettings updateAdvanced(@PathVariable Long productId,
                                           @Valid @RequestBody AdvancedSettings request) {
        return service.updateAdvanced(productId, request);
    }
}
