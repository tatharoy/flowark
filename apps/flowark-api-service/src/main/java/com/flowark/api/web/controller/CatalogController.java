package com.flowark.api.web.controller;

import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.DialectExamples;
import com.flowark.linking.Dialect;
import com.flowark.linking.DialectRegistry;
import com.flowark.model.catalog.DialectInfo;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Comparator;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/catalog")
@Tag(name = "Catalog")
public class CatalogController {

    private final DialectRegistry registry;
    private final DialectExamples examples;

    public CatalogController(DialectRegistry registry, DialectExamples examples) {
        this.registry = registry;
        this.examples = examples;
    }

    @GetMapping("/dialects")
    @Operation(operationId = "listDialects", summary = "List the tool vendors Flowark builds links for",
            description = "Returns every vendor dialect the link engine knows, with the link kinds it offers "
                    + "(`log_search`, `service`, `trace`, `problems`) and one real example link per kind. The Tools "
                    + "step uses it to offer only the 'What it is for' options a vendor supports and to show what "
                    + "the built-in link looks like. A vendor that is not listed still works through "
                    + "the generic dialect: the link opens the tool and the query is shown to copy.\n\n"
                    + "Example: `GET /api/v1/catalog/dialects`")
    @Errors({})
    public List<DialectInfo> dialects() {
        return registry.all().stream().sorted(Comparator.comparing(Dialect::vendor)).map(d -> new DialectInfo(d.vendor(),
                d.label(), d.version(), d.aliases(), List.copyOf(d.kinds()), examples.of(d.vendor()))).toList();
    }
}
