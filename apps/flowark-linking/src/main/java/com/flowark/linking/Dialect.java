package com.flowark.linking;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** How one vendor writes queries and URLs, at one version. The only vendor-specific part of the engine. */
public interface Dialect {

    /** Lowercase vendor key, for example {@code splunk}. */
    String vendor();

    String label();

    /** Semantic version of the content, for example {@code 1.2.0}. */
    String version();

    /** Major version; golden examples of a major version never change. */
    int major();

    /** Other vendor keys that map to this dialect (for example {@code elk}). */
    List<String> aliases();

    /** The link kinds this vendor offers. */
    Set<LinkKind> kinds();

    Optional<KindSpec> kind(LinkKind kind);

    /** The vendor's own field name for a role, used when no attribute names the field. */
    Optional<String> roleField(AttributeRole role);

    /** Roles that say where to search (index, log group...); several values are searched together. */
    Set<AttributeRole> sourceRoles();

    /** Values that mean an error for the level field, used by Errors only. */
    List<String> errorValues();

    /** Default values of tool variables. */
    Map<String, String> variables();

    /** How the vendor's tool can be hosted with this file's links; empty when the file does not depend on it. */
    default List<Hosting> hostings() {
        return List.of();
    }

    /** The hosting the address matches, else this file's default hosting. */
    default Optional<Hosting> hostingFor(String address) {
        return hostings().stream().filter(h -> h.matches(address)).findFirst()
                .or(() -> hostings().stream().filter(Hosting::byDefault).findFirst());
    }

    default boolean supports(LinkKind kind) {
        return kind(kind).isPresent();
    }
}
