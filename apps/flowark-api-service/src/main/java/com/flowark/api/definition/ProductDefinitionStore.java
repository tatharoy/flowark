package com.flowark.api.definition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.model.configuration.ConfigurationPlan;
import com.flowark.model.enums.ConfigurationMode;

/**
 * Where a product definition lives. The definition is one self-contained document per product, so it can be kept in
 * relational tables (the only implementation today) or as a single JSON document in a document database.
 */
public interface ProductDefinitionStore {

    /** The current definition of the product. */
    ObjectNode load(Long productId);

    /**
     * Applies a definition atomically.
     *
     * @param mode   merge only creates and updates; sync also deletes what the document leaves out (when {@code prune})
     * @param dryRun when true nothing is written; the returned plan says what would happen
     */
    ConfigurationPlan save(Long productId, JsonNode document, ConfigurationMode mode, boolean prune, boolean dryRun);
}
