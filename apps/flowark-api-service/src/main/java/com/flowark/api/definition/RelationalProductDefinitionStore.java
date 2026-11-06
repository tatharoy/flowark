package com.flowark.api.definition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.model.configuration.ConfigurationPlan;
import com.flowark.model.enums.ConfigurationMode;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/** Keeps the definition in the relational tables, going through the same services as the individual APIs. */
@Component
public class RelationalProductDefinitionStore implements ProductDefinitionStore {

    private final DefinitionExporter exporter;
    private final DefinitionApplier applier;

    public RelationalProductDefinitionStore(DefinitionExporter exporter, DefinitionApplier applier) {
        this.exporter = exporter;
        this.applier = applier;
    }

    @Override
    @Transactional(readOnly = true)
    public ObjectNode load(Long productId) {
        return exporter.export(productId);
    }

    /** One transaction: a dry run or any error rolls everything back, so a document is applied entirely or not at all. */
    @Override
    @Transactional
    public ConfigurationPlan save(Long productId, JsonNode document, ConfigurationMode mode, boolean prune,
                                  boolean dryRun) {
        ConfigurationPlan plan = applier.apply(productId, document, mode, prune, dryRun);
        if (dryRun || !plan.valid()) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return plan;
    }
}
