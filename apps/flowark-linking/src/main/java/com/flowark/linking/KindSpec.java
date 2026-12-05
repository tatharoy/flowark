package com.flowark.linking;

import com.flowark.model.enums.AttributeRole;
import java.util.Map;
import java.util.Set;

/**
 * Everything a dialect says about one link kind: how a field becomes a clause, how clauses are joined, the time style and
 * the URL pattern. Immutable; read from a dialect file.
 *
 * @param identifierRoles roles that may carry the identifier for this kind
 * @param requiredRoles   roles that must be present (for example a service name for a health link)
 * @param fieldRoles      when not empty, only fields with these roles enter the query
 * @param omitRoles       roles that never become clauses (for example a log group that is only a placeholder)
 * @param queryPrefix     text before the first clause, for example {@code search }; may hold {@code {{placeholders}}}
 * @param querySuffix     text after the last clause, for example the closing {@code  }} of a TraceQL query
 * @param clauseFormat   one clause with {@code {field}} and {@code {value}}
 * @param quote           character around values, or empty
 * @param escape          replacements applied to a value before quoting, keyed by one character
 * @param join            text between clauses
 * @param anyOfFormat     wraps several alternatives, with {@code {clauses}}
 * @param anyOfJoin       text between alternatives
 * @param groupFormat     wraps the fields of one system in a workflow-wide search, with {@code {clauses}}
 * @param listFormat      writes a list of services, with {@code {items}}
 * @param listJoin        text between services
 * @param time            time style of {@code {{from}}} and {@code {{to}}}
 * @param pattern         URL pattern with {@code {{placeholders}}}, or null when the dialect has none
 * @param encoding        how placeholder values are written into the URL
 * @param freeTextFormat  how an identifier is searched as plain text in the log message when no field of its role is mapped
 *                        (for example {@code contains(content, {value})}); null when the dialect has no such search
 * @param emptyQuery      the query when there is no clause at all (a prefix that ends in {@code filter} would be invalid
 *                        on its own); null means the prefix and suffix, trimmed
 */
public record KindSpec(Set<AttributeRole> identifierRoles, Set<AttributeRole> requiredRoles, Set<AttributeRole> fieldRoles,
                       Set<AttributeRole> omitRoles, String queryPrefix, String querySuffix, String clauseFormat, String quote,
                       Map<String, String> escape, String join, String anyOfFormat, String anyOfJoin, String groupFormat,
                       String listFormat, String listJoin, TimeStyle time, String pattern, UrlEncoding encoding,
                       String freeTextFormat, String emptyQuery) {
}
