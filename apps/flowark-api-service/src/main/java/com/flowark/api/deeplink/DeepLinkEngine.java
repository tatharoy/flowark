package com.flowark.api.deeplink;

import com.flowark.api.deeplink.adapter.ToolAdapter;
import com.flowark.model.enums.ToolVendor;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Chooses the search template for a tool (its own override, else the vendor default) and renders it. */
@Component
public class DeepLinkEngine {

    private final Map<ToolVendor, ToolAdapter> adapters = new EnumMap<>(ToolVendor.class);

    public DeepLinkEngine(List<ToolAdapter> adapterBeans) {
        adapterBeans.forEach(a -> adapters.put(a.vendor(), a));
    }

    public Optional<String> templateFor(ToolVendor vendor, String customTemplate) {
        if (customTemplate != null && !customTemplate.isBlank()) {
            return Optional.of(customTemplate);
        }
        ToolAdapter adapter = adapters.get(vendor);
        return adapter == null ? Optional.empty() : Optional.ofNullable(adapter.defaultSearchTemplate());
    }

    public Optional<LinkRenderer.Rendered> render(ToolVendor vendor, String customTemplate,
                                                  Map<String, String> variables) {
        return templateFor(vendor, customTemplate).map(t -> LinkRenderer.render(t, variables));
    }
}
