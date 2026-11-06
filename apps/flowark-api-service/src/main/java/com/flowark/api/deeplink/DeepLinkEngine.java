package com.flowark.api.deeplink;

import com.flowark.api.deeplink.adapter.ToolAdapter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Chooses the search template for a tool (its own override, else the vendor default) and renders it. */
@Component
public class DeepLinkEngine {

    private static final ToolAdapter GENERIC = new ToolAdapter() {
        @Override
        public String vendor() {
            return "generic";
        }

        @Override
        public String defaultSearchTemplate() {
            return null;
        }
    };

    /** The filter text for a link: {@code display} as shown to people, {@code token} as inserted into the query. */
    public record Filters(String display, String token) {
    }

    private final Map<String, ToolAdapter> adapters = new HashMap<>();

    public DeepLinkEngine(List<ToolAdapter> adapterBeans) {
        adapterBeans.forEach(a -> adapters.put(a.vendor().toLowerCase(Locale.ROOT), a));
    }

    private ToolAdapter adapter(String vendor) {
        return vendor == null ? GENERIC : adapters.getOrDefault(vendor.toLowerCase(Locale.ROOT), GENERIC);
    }

    public Optional<String> templateFor(String vendor, String customTemplate) {
        if (customTemplate != null && !customTemplate.isBlank()) {
            return Optional.of(customTemplate);
        }
        return Optional.ofNullable(adapter(vendor).defaultSearchTemplate());
    }

    /** True when the tool's search template has a {@code {{filters}}} token, so attribute fields reach the query. */
    public boolean supportsFilters(String vendor, String customTemplate) {
        return templateFor(vendor, customTemplate).map(t -> t.contains("{{filters}}")).orElse(false);
    }

    /** Builds the filter clauses in the vendor's syntax from (field name, value) pairs. */
    public Filters filters(String vendor, List<Map.Entry<String, String>> fields) {
        ToolAdapter adapter = adapter(vendor);
        List<String> clauses = fields.stream().map(f -> adapter.clause(f.getKey(), f.getValue())).toList();
        if (clauses.isEmpty()) {
            return new Filters(null, "");
        }
        return new Filters(String.join(adapter.separator(), clauses),
                adapter.separator() + String.join(adapter.separator(), clauses));
    }

    public Optional<LinkRenderer.Rendered> render(String vendor, String customTemplate,
                                                  Map<String, String> variables) {
        return templateFor(vendor, customTemplate).map(t -> LinkRenderer.render(t, variables));
    }
}
