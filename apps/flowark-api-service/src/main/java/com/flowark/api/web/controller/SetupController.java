package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.SetupService;
import com.flowark.model.setup.SetupStateDto;
import com.flowark.model.setup.SetupStepRequest;
import com.flowark.model.setup.ValidateToolRequest;
import com.flowark.model.setup.ValidationResultDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/setup")
@Tag(name = "Setup Wizard")
public class SetupController {

    private final SetupService service;

    public SetupController(SetupService service) {
        this.service = service;
    }

    @GetMapping("/state")
    @Operation(operationId = "getSetupState", summary = "Get the wizard progress",
            description = "Returns the last saved step and the data collected so far, so the wizard can resume "
                    + "where the user left off. A product that has never started the wizard returns step 1 with "
                    + "its current name.")
    @Errors(404)
    public SetupStateDto state(@PathVariable Long productId) {
        log.info("get the setup wizard state of product {}", productId);
        SetupStateDto state = service.state(productId);
        log.debug("setup wizard of product {} is at step {} (completed {})", productId, state.currentStep(),
                state.completed());
        return state;
    }

    @PutMapping("/state")
    @Operation(operationId = "saveSetupStep", summary = "Save a wizard step",
            description = "Saves progress after a step. Send the complete data collected so far; steps 1 up to the "
                    + "step you are saving are validated, and an incomplete step is rejected with `details` "
                    + "naming the fields.\n\n"
                    + "1. product name  2. mode (`ai_assisted` or `links_only`; saved on the "
                    + "product, not by the wizard)  3. tools with base URLs  "
                    + "4. nothing to collect (identifier fields are set per system)  5. review. "
                    + "Going back is saving a lower step number.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "After step 4", value = ApiExamples.SETUP_STEP))))
    @Errors({400, 404})
    public SetupStateDto saveStep(@PathVariable Long productId, @Valid @RequestBody SetupStepRequest request) {
        log.info("save setup wizard step {} of product {}", request.step(), productId);
        SetupStateDto state = service.saveStep(productId, request);
        log.info("setup wizard step {} of product {} saved (now at step {})", request.step(), productId,
                state.currentStep());
        return state;
    }

    @PostMapping("/complete")
    @Operation(operationId = "completeSetup", summary = "Finish the wizard",
            description = "Applies the saved choices: renames the product, creates (or updates) the selected "
                    + "tools with their base URL in every environment and the identifier fields, creates a "
                    + "`default` environment if the product has none, and marks setup as completed. All five "
                    + "steps must have been saved. The wizard can be run again to reconfigure.")
    @Errors({400, 404, 409})
    public SetupStateDto complete(@PathVariable Long productId) {
        log.info("complete the setup wizard of product {}", productId);
        SetupStateDto state = service.complete(productId);
        log.info("setup wizard of product {} completed: {}", productId, state.completed());
        return state;
    }

    @PostMapping("/validate-tool")
    @Operation(operationId = "validateToolUrl", summary = "Check a tool URL",
            description = "Checks that a tool URL is a well-formed absolute http(s) URL. It does **not** connect "
                    + "to it: Flowark is read-only and never calls your tools, and this also prevents the "
                    + "endpoint from being used to probe internal hosts.")
    @Errors({400, 404})
    public ValidationResultDto validateTool(@PathVariable Long productId,
                                            @Valid @RequestBody ValidateToolRequest request) {
        log.info("check a tool address for product {} (format only)", productId);
        ValidationResultDto result = service.validateTool(productId, request);
        log.info("tool address for product {} checked: valid {}", productId, result.valid());
        return result;
    }
}
