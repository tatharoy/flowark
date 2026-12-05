package com.flowark.linking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.util.List;

/** Small in-memory dialects so the unit tests do not depend on the shipped vendor files. */
final class EngineTestSupport {

    static final String GENERIC = """
            formatVersion: 1
            vendor: generic
            version: 1.0.0
            aliases: [custom]
            links:
              log_search:
                identifierRoles: [correlation_id, object_id]
                clause: { format: "{field}={value}", quote: '"' }
                join: " "
                url: { pattern: "{{base_url}}", encoding: none }
            """;

    static final String DEMO = """
            formatVersion: 1
            vendor: demo
            version: 2.1.0
            label: Demo
            aliases: [dm]
            roleFields: { service: svc, level: sev }
            sourceRoles: [index]
            errorValues: [bad, worse]
            variables: { app: main }
            links:
              log_search:
                identifierRoles: [correlation_id]
                queryPrefix: "find "
                clause: { format: "{field}:{value}", quote: "'", escape: { "'": "''" } }
                join: " & "
                anyOf: { format: "[{clauses}]", join: " | " }
                time: { style: epoch_seconds }
                url: { pattern: "{{base_url}}/s/{{app}}?q={{query}}&a={{from}}&b={{to}}&f={{filters}}", encoding: query }
              service:
                requiredRoles: [service]
                url: { pattern: "{{base_url}}/svc/{{role.service}}", encoding: query }
              trace:
                identifierRoles: [correlation_id]
                url: { pattern: "{{base_url}}/t?q={{query}}&unknown={{nope}}", encoding: query }
            """;

    /** A stream selector in the query prefix, line filters as clauses, and a URL that keeps the query inside JSON. */
    static final String PREFIXED = """
            formatVersion: 1
            vendor: prefixed
            version: 1.0.0
            variables: { label: app, services: ".+" }
            links:
              log_search:
                identifierRoles: [correlation_id, object_id]
                fieldRoles: [message]
                queryPrefix: '{{{var.label}}=~"{{services}}"} '
                clause: { format: "|= {value}", quote: '"', escape: { '"': '\\"', '\\': '\\\\' } }
                join: " "
                list: { join: "|" }
                url: { pattern: "{{base_url}}/x?j=%22{{query}}%22", encoding: json }
            """;

    /** A query wrapped in braces: text before the clauses (queryPrefix) and after them (querySuffix). */
    static final String BRACED = """
            formatVersion: 1
            vendor: braced
            version: 1.0.0
            links:
              trace:
                identifierRoles: [correlation_id, object_id]
                fieldRoles: [message]
                queryPrefix: "{ "
                querySuffix: " }"
                clause: { format: "span.{field} = {value}", quote: '"' }
                url: { pattern: "{{base_url}}/t?q={{query}}", encoding: query }
            """;

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    /** Can search an identifier as plain text in the log message; has a standard field for correlation ids only. */
    static final String FREETEXT = """
            formatVersion: 1
            vendor: freetext
            version: 1.0.0
            label: Free text
            roleFields: { correlation_id: corrId }
            links:
              log_search:
                identifierRoles: [correlation_id, object_id]
                freeText: { format: "contains(msg, {value})" }
                clause: { format: "{field} == {value}", quote: '"', escape: { '"': '\\"' } }
                join: " and "
                url: { pattern: "{{base_url}}?q={{query}}", encoding: query }
            """;

    /** Like FREETEXT but its standard fields include one for object ids. */
    static final String FREETEXT_WITH_OBJECT_FIELD = FREETEXT.replace("vendor: freetext", "vendor: freetextobj")
            .replace("roleFields: { correlation_id: corrId }", "roleFields: { correlation_id: corrId, object_id: objId }");

    private EngineTestSupport() {
    }

    static YamlDialect dialect(String yaml) {
        try {
            return YamlDialect.parse(YAML.readTree(yaml), "test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static DialectRegistry registry() {
        return DialectRegistry.of(List.of(dialect(GENERIC), dialect(DEMO), dialect(PREFIXED), dialect(BRACED),
                dialect(FREETEXT), dialect(FREETEXT_WITH_OBJECT_FIELD)));
    }
}
