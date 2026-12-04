package com.flowark.api.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.flowark.api.definition.DefinitionSchemaValidator;
import com.flowark.api.definition.ProductDefinitionStore;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.configuration.ConfigurationIssue;
import com.flowark.model.configuration.ConfigurationPlan;
import com.flowark.model.enums.ConfigurationMode;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Reads, checks and applies the product definition document. */
@Slf4j
@Service
public class ConfigurationService {

    private static final int MAX_DOCUMENT_BYTES = 5 * 1024 * 1024;

    /** Strict JSON, plus comments and trailing commas so a hand-written file can be annotated. */
    private final ObjectMapper reader = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .enable(JsonReadFeature.ALLOW_YAML_COMMENTS)
            .enable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .build();

    private final ProductService products;
    private final ProductDefinitionStore store;
    private final DefinitionSchemaValidator schema;

    public ConfigurationService(ProductService products, ProductDefinitionStore store,
                                DefinitionSchemaValidator schema) {
        this.products = products;
        this.store = store;
        this.schema = schema;
    }

    public JsonNode get(Long productId) {
        products.require(productId);
        return store.load(productId);
    }

    /** Checks the document and reports what applying it would do, without writing anything. */
    public ConfigurationPlan validate(Long productId, String body, ConfigurationMode mode) {
        return run(productId, body, mode, true, true);
    }

    /**
     * Applies the document. A dry run returns the plan; a real run that finds errors fails with 400 and changes
     * nothing.
     */
    public ConfigurationPlan apply(Long productId, String body, ConfigurationMode mode, boolean prune, boolean dryRun) {
        if (mode == ConfigurationMode.SYNC && !prune) {
            throw new BadRequestException("Mode sync deletes what the document leaves out; pass prune=true to confirm");
        }
        if (mode == ConfigurationMode.MERGE && prune) {
            throw new BadRequestException("prune only applies to mode sync");
        }
        ConfigurationPlan plan = run(productId, body, mode, prune, dryRun);
        if (!plan.valid() && !dryRun) {
            throw new BadRequestException("The product definition is invalid; nothing was changed",
                    plan.errors().stream().map(e -> new FieldErrorDetail(e.pointer(), message(e))).toList());
        }
        return plan;
    }

    private ConfigurationPlan run(Long productId, String body, ConfigurationMode mode, boolean prune, boolean dryRun) {
        products.require(productId);
        ConfigurationMode effective = mode == null ? ConfigurationMode.MERGE : mode;
        JsonNode document;
        try {
            if (body == null || body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_DOCUMENT_BYTES) {
                throw new BadRequestException("The document is empty or larger than 5 MB");
            }
            document = reader.readTree(body);
        } catch (JsonProcessingException e) {
            return invalid(effective, dryRun, new ConfigurationIssue("", "The document is not valid JSON: "
                    + e.getOriginalMessage(), null));
        }
        List<ConfigurationIssue> problems = schema.validate(document);
        if (!problems.isEmpty()) {
            log.debug("definition for product {} fails the schema with {} problem(s); nothing is written", productId,
                    problems.size());
            return new ConfigurationPlan(false, effective, dryRun, false, List.of(), problems, List.of());
        }
        ConfigurationPlan plan = store.save(productId, document, effective, prune, dryRun);
        log.debug("definition for product {} (mode {}, prune {}, dry run {}): valid {}, applied {}, {} change(s), "
                + "{} error(s), {} warning(s)", productId, effective, prune, dryRun, plan.valid(), plan.applied(),
                plan.changes().size(), plan.errors().size(), plan.warnings().size());
        return plan;
    }

    private static ConfigurationPlan invalid(ConfigurationMode mode, boolean dryRun, ConfigurationIssue issue) {
        return new ConfigurationPlan(false, mode, dryRun, false, List.of(), List.of(issue), List.of());
    }

    private static String message(ConfigurationIssue issue) {
        return issue.suggestion() == null ? issue.message() : issue.message() + " " + issue.suggestion();
    }
}
