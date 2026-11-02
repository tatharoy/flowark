package com.flowark.api.web.controller;

import com.flowark.api.service.InvestigationService;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.investigation.InvestigationResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products/{productId}/investigations")
public class InvestigationController {

    private final InvestigationService service;

    public InvestigationController(InvestigationService service) {
        this.service = service;
    }

    @PostMapping
    public InvestigationResult investigate(@PathVariable Long productId,
                                           @Valid @RequestBody InvestigationRequest request) {
        return service.investigate(productId, request);
    }
}
