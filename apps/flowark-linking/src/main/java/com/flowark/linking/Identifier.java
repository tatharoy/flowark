package com.flowark.linking;

import com.flowark.model.enums.AttributeRole;

/**
 * The value being searched for.
 *
 * @param role  correlation_id (default) or object_id; the field with this role carries the value
 * @param value the identifier
 */
public record Identifier(AttributeRole role, String value) {

    public Identifier {
        role = role == null ? AttributeRole.CORRELATION_ID : role;
    }
}
