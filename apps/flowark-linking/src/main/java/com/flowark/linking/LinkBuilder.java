package com.flowark.linking;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.MissingReason;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Builds one link for one tool entry and one link kind from resolved fields. Pure and read-only: it never calls the tool.
 * The result is a link or a reason, never a guess. Vendor differences live in the dialect, not here.
 */
public final class LinkBuilder {

    private static final String LEADING_JOIN_NONE = "";
    /** Said on a link whose identifier is searched as plain text in the log message. */
    public static final String FREE_TEXT_WARNING = "identifier searched as free text";
    /** A search anywhere: the identifier is looked for in its field or as free text, in one query. */
    public static final String ANYWHERE_WARNING = "identifier searched in its field or as free text";
    /** A search anywhere in a dialect with no free text search: the field only. */
    public static final String FIELD_ONLY_WARNING = "identifier searched in its field only";

    /** Roles that carry the identifier or are not filters. */
    private static final Set<AttributeRole> NOT_FILTERS = EnumSet.of(AttributeRole.CORRELATION_ID, AttributeRole.OBJECT_ID,
            AttributeRole.LEVEL, AttributeRole.MESSAGE, AttributeRole.TIMESTAMP);

    private final DialectRegistry registry;

    public LinkBuilder(DialectRegistry registry) {
        this.registry = registry;
    }

    public DialectRegistry registry() {
        return registry;
    }

    public Built build(BuildRequest r) {
        // the tool's address picks the hosting (SaaS or self-hosted) and so the dialect file
        Dialect dialect = registry.resolve(r.vendor(), r.address()).dialect();
        boolean ownPattern = r.kind() == LinkKind.LOG_SEARCH && r.toolPattern() != null && !r.toolPattern().isBlank();
        Optional<KindSpec> found = dialect.kind(r.kind());
        if (found.isEmpty() && ownPattern) {
            found = registry.generic().kind(LinkKind.LOG_SEARCH);
        }
        if (found.isEmpty()) {
            return Built.missing(MissingReason.KIND_NOT_SUPPORTED, dialect.label() + " does not offer "
                    + r.kind().value().replace('_', ' ') + " links");
        }
        KindSpec spec = found.get();
        String pattern = ownPattern ? r.toolPattern() : spec.pattern();
        if (pattern == null || pattern.isBlank()) {
            return Built.missing(MissingReason.NO_TEMPLATE, "No search URL template for this link kind");
        }
        if (r.address() == null || r.address().isBlank()) {
            return Built.missing(MissingReason.NO_ADDRESS_IN_ENVIRONMENT, "The tool has no address in this environment");
        }
        Built blocked = checkIdentifier(r, spec);
        if (blocked != null) {
            return blocked;
        }
        List<String> services = services(r);
        for (AttributeRole needed : spec.requiredRoles()) {
            boolean present = r.fields().stream().anyMatch(f -> f.role() == needed)
                    || needed == AttributeRole.SERVICE && !services.isEmpty();
            if (!present) {
                return Built.missing(MissingReason.NEEDS_ATTRIBUTES, "Needs a field with the role "
                        + needed.value().replace('_', ' '));
            }
        }
        return assemble(r, dialect, spec, pattern, ownPattern ? UrlEncoding.QUERY : spec.encoding(), services);
    }

    private static Built checkIdentifier(BuildRequest r, KindSpec spec) {
        boolean wantsIdentifier = !spec.identifierRoles().isEmpty();
        if (r.kind() == LinkKind.TRACE && (r.identifier() == null || r.identifier().value() == null)) {
            return Built.missing(MissingReason.IDENTIFIER_REQUIRED, "A trace follows one request: add a correlation or "
                    + "object id");
        }
        if (wantsIdentifier && r.identifier() != null && !spec.identifierRoles().contains(r.identifier().role())) {
            return Built.missing(MissingReason.IDENTIFIER_REQUIRED, "This tool cannot search by "
                    + r.identifier().role().value().replace('_', ' '));
        }
        return null;
    }

    private static List<String> services(BuildRequest r) {
        if (!r.services().isEmpty()) {
            return r.services();
        }
        Set<String> out = new LinkedHashSet<>();
        r.fields().stream().filter(f -> f.role() == AttributeRole.SERVICE).forEach(f -> out.add(f.value()));
        return List.copyOf(out);
    }

    private Built assemble(BuildRequest r, Dialect dialect, KindSpec spec, String pattern, UrlEncoding encoding,
                           List<String> services) {
        List<ResolvedField> selected = select(r.fields(), spec, r.excluded());
        List<String> fieldClauses;
        if (!r.groups().isEmpty() && r.kind() == LinkKind.LOG_SEARCH) {
            fieldClauses = acrossSystems(r, dialect, spec);
        } else {
            fieldClauses = clauses(selected, dialect, spec);
        }
        List<String> all = new ArrayList<>(fieldClauses);
        if (r.errorsOnly() && r.kind() == LinkKind.LOG_SEARCH) {
            errorClause(r, dialect, spec).ifPresent(all::add);
        }
        String filtersToken = all.isEmpty() ? LEADING_JOIN_NONE : spec.join() + String.join(spec.join(), all);
        String filters = all.isEmpty() ? null : String.join(spec.join(), all);
        String idField = null;
        List<String> warnings = new ArrayList<>();
        if (r.identifier() != null && r.identifier().value() != null && !spec.identifierRoles().isEmpty()) {
            if (r.searchAnywhere() && r.kind() == LinkKind.LOG_SEARCH) {
                Anywhere any = anywhere(r, dialect, spec);
                all.add(any.clause());
                idField = any.firstField();
                warnings.add(any.warning());
            } else if (searchesFreeText(r, dialect, spec)) {
                all.add(spec.freeTextFormat().replace("{value}", quote(spec, r.identifier().value())));
                warnings.add(FREE_TEXT_WARNING);
            } else {
                idField = identifierField(r, dialect);
                all.add(clause(spec, idField, r.identifier().value()));
            }
        }
        String prefix = prefix(r, dialect, spec, filtersToken, idField, services);
        String query = queryText(r, spec, prefix, all, services);
        Map<String, String> values = placeholders(r, dialect, spec, query, filtersToken, idField, services);
        UrlTemplate.Filled filled = UrlTemplate.fill(pattern, values, encoding);
        boolean carries = pattern.contains("{{query}}") || pattern.contains("{{filters}}") || pattern.contains("{{attr.");
        List<ResolvedField> used = carries ? usedFields(r, selected) : List.of();
        return new Built(filled.url(), query, filters, used, filled.unresolved(), null, null, List.copyOf(warnings));
    }

    /** The dialect's query prefix; {@code {{placeholders}}} in it (a stream selector, say) are filled, unencoded. */
    private String prefix(BuildRequest r, Dialect dialect, KindSpec spec, String filtersToken, String idField,
                          List<String> services) {
        if (!spec.queryPrefix().contains("{{")) {
            return spec.queryPrefix();
        }
        Map<String, String> values = placeholders(r, dialect, spec, "", filtersToken, idField, services);
        return UrlTemplate.fill(spec.queryPrefix(), values, UrlEncoding.NONE).url();
    }

    private static String queryText(BuildRequest r, KindSpec spec, String prefix, List<String> clauses,
                                    List<String> services) {
        return switch (r.kind()) {
            case SERVICE -> services.isEmpty() ? null : "service " + services.get(0);
            case PROBLEMS -> services.isEmpty() ? null : "problems for " + String.join(", ", services);
            default -> {
                String body = String.join(spec.join(), clauses);
                if (body.isEmpty()) {
                    yield spec.emptyQuery() != null ? spec.emptyQuery() : (prefix + spec.querySuffix()).trim();
                }
                yield prefix + body + spec.querySuffix();
            }
        };
    }

    private static List<ResolvedField> usedFields(BuildRequest r, List<ResolvedField> selected) {
        List<ResolvedField> used = new ArrayList<>(selected);
        r.groups().forEach(g -> g.forEach(f -> {
            if (!r.excluded().contains(f.name().toLowerCase(Locale.ROOT)) && !used.contains(f)) {
                used.add(f);
            }
        }));
        return used;
    }

    private static List<ResolvedField> select(List<ResolvedField> fields, KindSpec spec, Set<String> excluded) {
        List<ResolvedField> out = new ArrayList<>();
        for (ResolvedField f : fields) {
            if (excluded.contains(f.name().toLowerCase(Locale.ROOT)) || f.role() != null && NOT_FILTERS.contains(f.role())
                    || f.role() != null && spec.omitRoles().contains(f.role())) {
                continue;
            }
            if (!spec.fieldRoles().isEmpty() && (f.role() == null || !spec.fieldRoles().contains(f.role()))) {
                continue;
            }
            if (out.stream().noneMatch(o -> o.name().equals(f.name()) && o.value().equals(f.value()))) {
                out.add(f);
            }
        }
        return out;
    }

    /** One clause per field; several values of a "where to search" field (index, log group) are searched together. */
    private static List<String> clauses(List<ResolvedField> fields, Dialect dialect, KindSpec spec) {
        Map<String, List<String>> sourceValues = new LinkedHashMap<>();
        for (ResolvedField f : fields) {
            if (f.role() != null && dialect.sourceRoles().contains(f.role())) {
                List<String> values = sourceValues.computeIfAbsent(f.name(), k -> new ArrayList<>());
                if (!values.contains(f.value())) {
                    values.add(f.value());
                }
            }
        }
        List<String> out = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        for (ResolvedField f : fields) {
            List<String> values = sourceValues.get(f.name());
            if (values == null || f.role() == null || !dialect.sourceRoles().contains(f.role())) {
                out.add(clause(spec, f.name(), f.value()));
            } else if (done.add(f.name())) {
                out.add(anyOf(spec, values.stream().map(v -> clause(spec, f.name(), v)).toList()));
            }
        }
        return out;
    }

    /** Workflow-wide search: clauses shared by every system once, then one group per system, ORed. */
    private List<String> acrossSystems(BuildRequest r, Dialect dialect, KindSpec spec) {
        List<List<String>> per = new ArrayList<>();
        for (List<ResolvedField> group : r.groups()) {
            per.add(clauses(select(group, spec, r.excluded()), dialect, spec));
        }
        if (per.isEmpty()) {
            return List.of();
        }
        List<String> shared = new ArrayList<>(per.get(0));
        per.forEach(p -> shared.retainAll(p));
        List<String> parts = new ArrayList<>();
        for (List<String> p : per) {
            List<String> rest = new ArrayList<>(p);
            rest.removeAll(shared);
            if (!rest.isEmpty() && !parts.contains(groupText(spec, rest))) {
                parts.add(groupText(spec, rest));
            }
        }
        List<String> out = new ArrayList<>(shared);
        if (parts.size() == 1) {
            out.add(parts.get(0));
        } else if (parts.size() > 1) {
            out.add(spec.anyOfFormat().replace("{clauses}", String.join(spec.anyOfJoin(), parts)));
        }
        return out;
    }

    private static String groupText(KindSpec spec, List<String> clauses) {
        String joined = String.join(spec.join(), clauses);
        return clauses.size() > 1 ? spec.groupFormat().replace("{clauses}", joined) : joined;
    }

    private static String anyOf(KindSpec spec, List<String> clauses) {
        return clauses.size() == 1 ? clauses.get(0)
                : spec.anyOfFormat().replace("{clauses}", String.join(spec.anyOfJoin(), clauses));
    }

    private static Optional<String> errorClause(BuildRequest r, Dialect dialect, KindSpec spec) {
        List<ResolvedField> levels = r.fields().stream().filter(f -> f.role() == AttributeRole.LEVEL).toList();
        String name;
        List<String> values;
        if (!levels.isEmpty()) {
            name = levels.get(0).name();
            values = levels.stream().map(ResolvedField::value).distinct().toList();
        } else {
            name = dialect.roleField(AttributeRole.LEVEL).orElse(null);
            values = dialect.errorValues();
        }
        if (name == null || values.isEmpty()) {
            return Optional.empty();
        }
        String field = name;
        return Optional.of(anyOf(spec, values.stream().map(v -> clause(spec, field, v)).toList()));
    }

    /**
     * An object id (an order, a payment, a customer...) is not a field the logs carry in a fixed place: when no field with that
     * role is mapped for the system or tool, the dialect has no standard field for it and can search plain text, it is searched
     * in the log message.
     * A correlation id keeps its field (the dialect's default name), because logs carry it as an attribute.
     */
    private static boolean searchesFreeText(BuildRequest r, Dialect dialect, KindSpec spec) {
        return r.identifier().role() == AttributeRole.OBJECT_ID && spec.freeTextFormat() != null
                && dialect.roleField(AttributeRole.OBJECT_ID).isEmpty()
                && r.fields().stream().noneMatch(f -> f.role() == AttributeRole.OBJECT_ID);
    }

    /** The identifier clause of a search anywhere, the first field name it used, and what to tell the user. */
    private record Anywhere(String clause, String firstField, String warning) {
    }

    /**
     * Looks for the identifier in its field (exact) or as free text in the message, in one clause, so one read covers both:
     * the correlation field (mapped, the dialect's standard one, or {@code correlationId}), the mapped object id fields and
     * the dialect's standard object id field, then the dialect's free text search. A dialect without a free text search keeps
     * the fields only; one whose clauses name no field (a line filter) is free text already.
     */
    private static Anywhere anywhere(BuildRequest r, Dialect dialect, KindSpec spec) {
        String value = r.identifier().value();
        Set<String> names = new LinkedHashSet<>();
        r.fields().stream().filter(f -> f.role() == AttributeRole.CORRELATION_ID).forEach(f -> names.add(f.name()));
        if (names.isEmpty()) {
            names.add(dialect.roleField(AttributeRole.CORRELATION_ID).orElse("correlationId"));
        }
        r.fields().stream().filter(f -> f.role() == AttributeRole.OBJECT_ID).forEach(f -> names.add(f.name()));
        dialect.roleField(AttributeRole.OBJECT_ID).ifPresent(names::add);
        Set<String> parts = new LinkedHashSet<>();
        names.forEach(n -> parts.add(clause(spec, n, value)));
        boolean namesFields = spec.clauseFormat().contains("{field}");
        boolean freeText = spec.freeTextFormat() != null;
        if (freeText) {
            parts.add(spec.freeTextFormat().replace("{value}", quote(spec, value)));
        }
        String warning = freeText || !namesFields ? ANYWHERE_WARNING : FIELD_ONLY_WARNING;
        return new Anywhere(anyOf(spec, List.copyOf(parts)), names.iterator().next(), warning);
    }

    private static String identifierField(BuildRequest r, Dialect dialect) {
        AttributeRole role = r.identifier().role();
        return r.fields().stream().filter(f -> f.role() == role).map(ResolvedField::name).findFirst()
                .or(() -> dialect.roleField(role))
                .orElse(role == AttributeRole.OBJECT_ID ? "objectId" : "correlationId");
    }

    private static String clause(KindSpec spec, String field, String value) {
        return spec.clauseFormat().replace("{field}", field).replace("{value}", quote(spec, value));
    }

    private static String quote(KindSpec spec, String value) {
        StringBuilder escaped = new StringBuilder();
        for (char c : value.toCharArray()) {
            String replacement = spec.escape().get(String.valueOf(c));
            escaped.append(replacement == null ? String.valueOf(c) : replacement);
        }
        return spec.quote() + escaped + spec.quote();
    }

    private static Map<String, String> placeholders(BuildRequest r, Dialect dialect, KindSpec spec, String query,
                                                    String filtersToken, String idField, List<String> services) {
        Map<String, String> v = new LinkedHashMap<>(dialect.variables());
        v.putAll(r.variables());
        new LinkedHashMap<>(v).forEach((k, val) -> v.put("var." + k, val));
        r.fields().forEach(f -> v.put("attr." + f.name(), f.value()));
        for (ResolvedField f : r.fields()) {
            if (f.role() != null) {
                v.putIfAbsent("role." + f.role().value(), f.value());
            }
        }
        if (!services.isEmpty()) {
            v.putIfAbsent("role.service", services.get(0));
            v.put("services", listText(spec, services));
        }
        v.put(UrlTemplate.BASE_URL, r.address());
        v.put("query", query == null ? "" : query);
        v.put("filters", filtersToken);
        v.put("from", spec.time().format(r.from()));
        v.put("to", spec.time().format(r.to()));
        v.put("time_from", r.from().truncatedTo(ChronoUnit.SECONDS).toString());
        v.put("time_to", r.to().truncatedTo(ChronoUnit.SECONDS).toString());
        v.put("time_from_epoch", String.valueOf(r.from().toEpochMilli()));
        v.put("time_to_epoch", String.valueOf(r.to().toEpochMilli()));
        v.put("index", r.fields().stream().filter(f -> f.role() == AttributeRole.INDEX).map(ResolvedField::value)
                .findFirst().orElse("*"));
        if (r.identifier() != null && r.identifier().value() != null) {
            v.put("identifier", r.identifier().value());
            v.put("correlation_id", r.identifier().value());
        }
        v.put("identifier_field", idField == null ? "correlationId" : idField);
        putIfPresent(v, "environment", r.environment());
        putIfPresent(v, "region", r.region());
        putIfPresent(v, "system_name", r.systemName());
        return v;
    }

    private static String listText(KindSpec spec, List<String> services) {
        return spec.listFormat().replace("{items}", String.join(spec.listJoin(), services));
    }

    private static void putIfPresent(Map<String, String> map, String key, String value) {
        if (value != null) {
            map.put(key, value);
        }
    }
}
