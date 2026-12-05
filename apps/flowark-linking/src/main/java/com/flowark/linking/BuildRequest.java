package com.flowark.linking;

import com.flowark.model.enums.LinkKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything needed to build one link for one tool entry and one link kind. Create it with {@link #builder(LinkKind)}.
 *
 * @param kind        the link kind to build
 * @param vendor      the tool's vendor key, or a pin such as {@code splunk@1}
 * @param toolPattern the tool's own URL pattern (log search only), or null
 * @param address     the tool's address in the chosen environment
 * @param fields      the resolved fields of one system (log search and trace), already filtered by binding and scope
 * @param groups      for a workflow-wide search: the fields of each system; shared clauses are written once
 * @param identifier  the identifier searched for, or null
 * @param errorsOnly  add the error clause to a log search
 * @param from        start of the time window
 * @param to          end of the time window
 * @param region      region used, or null
 * @param environment environment name
 * @param systemName  system name, or null
 * @param variables   the tool's own placeholder values
 * @param services    service names a problems or trace link covers (workflow-wide), or empty
 * @param excluded    lowercase field names to leave out of the query
 * @param searchAnywhere log search only: look for the identifier in its field (exact) or as free text in the message,
 *                    in one query
 */
public record BuildRequest(LinkKind kind, String vendor, String toolPattern, String address, List<ResolvedField> fields,
                           List<List<ResolvedField>> groups, Identifier identifier, boolean errorsOnly, Instant from,
                           Instant to, String region, String environment, String systemName, Map<String, String> variables,
                           List<String> services, Set<String> excluded, boolean searchAnywhere) {

    public static Builder builder(LinkKind kind) {
        return new Builder(kind);
    }

    /** Fills the optional parts with empty values. */
    public static final class Builder {
        private final LinkKind kind;
        private String vendor;
        private String toolPattern;
        private String address;
        private List<ResolvedField> fields = List.of();
        private List<List<ResolvedField>> groups = List.of();
        private Identifier identifier;
        private boolean errorsOnly;
        private Instant from = Instant.EPOCH;
        private Instant to = Instant.EPOCH.plusSeconds(3600);
        private String region;
        private String environment;
        private String systemName;
        private Map<String, String> variables = Map.of();
        private List<String> services = List.of();
        private Set<String> excluded = Set.of();
        private boolean searchAnywhere;

        private Builder(LinkKind kind) {
            this.kind = kind;
        }

        public Builder vendor(String value) {
            this.vendor = value;
            return this;
        }

        public Builder toolPattern(String value) {
            this.toolPattern = value;
            return this;
        }

        public Builder address(String value) {
            this.address = value;
            return this;
        }

        public Builder fields(List<ResolvedField> value) {
            this.fields = value == null ? List.of() : value;
            return this;
        }

        public Builder groups(List<List<ResolvedField>> value) {
            this.groups = value == null ? List.of() : value;
            return this;
        }

        public Builder identifier(Identifier value) {
            this.identifier = value;
            return this;
        }

        public Builder errorsOnly(boolean value) {
            this.errorsOnly = value;
            return this;
        }

        public Builder window(Instant start, Instant end) {
            this.from = start;
            this.to = end;
            return this;
        }

        public Builder region(String value) {
            this.region = value;
            return this;
        }

        public Builder environment(String value) {
            this.environment = value;
            return this;
        }

        public Builder systemName(String value) {
            this.systemName = value;
            return this;
        }

        public Builder variables(Map<String, String> value) {
            this.variables = value == null ? Map.of() : value;
            return this;
        }

        public Builder services(List<String> value) {
            this.services = value == null ? List.of() : value;
            return this;
        }

        public Builder excluded(Set<String> value) {
            this.excluded = value == null ? Set.of() : value;
            return this;
        }

        public Builder searchAnywhere(boolean value) {
            this.searchAnywhere = value;
            return this;
        }

        public BuildRequest build() {
            return new BuildRequest(kind, vendor, toolPattern, address, fields, groups, identifier, errorsOnly, from, to,
                    region, environment, systemName, variables, services, excluded, searchAnywhere);
        }
    }
}
