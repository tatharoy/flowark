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

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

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
        return DialectRegistry.of(List.of(dialect(GENERIC), dialect(DEMO)));
    }
}
