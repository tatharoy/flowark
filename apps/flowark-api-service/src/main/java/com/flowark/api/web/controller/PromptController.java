package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.PromptRunService;
import com.flowark.api.service.PromptService;
import com.flowark.model.prompt.PromptConversion;
import com.flowark.model.prompt.PromptConvertRequest;
import com.flowark.model.prompt.PromptDto;
import com.flowark.model.prompt.PromptRequest;
import com.flowark.model.prompt.PromptTestRequest;
import com.flowark.model.prompt.PromptTestResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The Prompt library of a product. */
@Slf4j
@RestController
@RequestMapping("/api/v1/products/{productId}/prompts")
@Tag(name = "Prompts")
public class PromptController {

    private final PromptService service;
    private final PromptRunService runs;

    public PromptController(PromptService service, PromptRunService runs) {
        this.service = service;
        this.runs = runs;
    }

    @GetMapping
    @Operation(operationId = "listPrompts", summary = "List the Prompt library",
            description = "The default prompts that ship with Flowark and the ones saved on this product, favorites "
                    + "first; within each group the defaults in their own order, then the saved ones by name. Everyone "
                    + "who opens the product sees the same library.")
    @Errors(404)
    public List<PromptDto> list(@PathVariable Long productId) {
        log.info("list prompts of product {}", productId);
        List<PromptDto> result = service.list(productId);
        log.debug("listed {} prompts of product {}", result.size(), productId);
        return result;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createPrompt", summary = "Save a prompt",
            description = "Adds a prompt. `text` may have the blanks {workflow}, {system}, {system2}, {system3} and "
                    + "one of {id} or {correlationId}. An optional `query` (Dynatrace, starting with fetch or "
                    + "timeseries) must have the same blanks as the text, in quotes. A name already used, an unknown "
                    + "blank or anything that looks like a token is refused with 400.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(examples = {
                    @ExampleObject(name = "A question", value = ApiExamples.PROMPT_CREATE),
                    @ExampleObject(name = "From a query", value = ApiExamples.PROMPT_FROM_QUERY)})))
    @Errors({400, 404, 409})
    public PromptDto create(@PathVariable Long productId, @Valid @RequestBody PromptRequest request) {
        log.info("create prompt for product {}", productId);
        PromptDto created = service.create(productId, request);
        log.info("prompt {} created for product {}", created.key(), productId);
        return created;
    }

    @PutMapping("/{key}")
    @Operation(operationId = "updatePrompt", summary = "Change a prompt",
            description = "Changes name, text, star or query. Send the `version` you read: when somebody else changed "
                    + "the prompt since, the answer is 409. A default has version 0 until its first change. When the "
                    + "query changes, the one before it is kept in `previousQuery`.")
    @Errors({400, 404, 409})
    public PromptDto update(@PathVariable Long productId, @PathVariable String key,
                            @Valid @RequestBody PromptRequest request) {
        log.info("update prompt of product {}", productId);
        PromptDto updated = service.update(productId, key, request);
        log.info("prompt {} of product {} updated", updated.key(), productId);
        return updated;
    }

    @DeleteMapping("/{key}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deletePrompt", summary = "Delete a prompt, or reset a default",
            description = "Deletes a saved prompt. A default cannot be deleted: its name and text go back to "
                    + "Flowark's own, and its star stays.")
    @Errors(404)
    public void delete(@PathVariable Long productId, @PathVariable String key) {
        log.info("delete prompt of product {}", productId);
        service.delete(productId, key);
    }

    @PostMapping("/convert")
    @Operation(operationId = "convertQueryToPrompt", summary = "Check a query and turn it into a prompt",
            description = "Has the agent service run the query once over the last hour and describe it: its steps, its "
                    + "values and what each can become, a name, words and the query with blanks. Nothing is saved and "
                    + "no row or log line is returned. 400 carries the tool's own message; 503 means Flowark cannot "
                    + "read the tool now (no agent service, no connection that allows run_panel_query, reading switched "
                    + "off, Links-Only, or the spend cap).",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    examples = @ExampleObject(name = "Errors of one service", value = ApiExamples.PROMPT_CONVERT))))
    @Errors({400, 404, 503})
    public PromptConversion convert(@PathVariable Long productId, @Valid @RequestBody PromptConvertRequest request) {
        log.info("convert a query for product {}", productId);
        PromptConversion result = runs.convert(productId, request);
        log.debug("query converted for product {}", productId);
        return result;
    }

    @PostMapping("/test")
    @Operation(operationId = "testPromptQuery", summary = "Run a query with test values",
            description = "Fills the blanks with `values` (system names and ids as typed; a system becomes its service "
                    + "name, everything is escaped), runs the query once over the last hour and returns only the number "
                    + "of rows and the time. 400 carries the tool's own message or says which value is missing.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    examples = @ExampleObject(name = "One system", value = ApiExamples.PROMPT_TEST))))
    @Errors({400, 404, 503})
    public PromptTestResult test(@PathVariable Long productId, @Valid @RequestBody PromptTestRequest request) {
        log.info("test a query for product {}", productId);
        PromptTestResult result = runs.test(productId, request);
        log.debug("query tested for product {}: {} rows", productId, result.rows());
        return result;
    }
}
