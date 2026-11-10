package com.flowark.linking;

import com.flowark.model.enums.AttributeRole;

/**
 * One final field after the layers were merged.
 *
 * @param name  field name as the tool knows it
 * @param value the value
 * @param role  what the field means, or null
 * @param layer the layer the value came from (tool, environment, platform, product, system, workflow)
 * @param owner the name of the object that holds the value
 */
public record ResolvedField(String name, String value, AttributeRole role, String layer, String owner) {

    public ResolvedField(String name, String value, AttributeRole role) {
        this(name, value, role, null, null);
    }
}
