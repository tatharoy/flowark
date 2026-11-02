package com.flowark.api.web.controller;

import com.flowark.api.service.SetupService;
import com.flowark.model.setup.SetupStateDto;
import com.flowark.model.setup.SetupStepRequest;
import com.flowark.model.setup.ValidateToolRequest;
import com.flowark.model.setup.ValidationResultDto;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products/{productId}/setup")
public class SetupController {

    private final SetupService service;

    public SetupController(SetupService service) {
        this.service = service;
    }

    @GetMapping("/state")
    public SetupStateDto state(@PathVariable Long productId) {
        return service.state(productId);
    }

    @PutMapping("/state")
    public SetupStateDto saveStep(@PathVariable Long productId, @Valid @RequestBody SetupStepRequest request) {
        return service.saveStep(productId, request);
    }

    @PostMapping("/complete")
    public SetupStateDto complete(@PathVariable Long productId) {
        return service.complete(productId);
    }

    @PostMapping("/validate-tool")
    public ValidationResultDto validateTool(@PathVariable Long productId,
                                            @Valid @RequestBody ValidateToolRequest request) {
        return service.validateTool(productId, request);
    }
}
