package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ProductService;
import com.flowark.model.common.PageResponse;
import com.flowark.model.product.ProductDto;
import com.flowark.model.product.ProductRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.Set;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Products")
public class ProductController {

    private final ProductService service;

    public ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping
    @Operation(operationId = "listProducts", summary = "List products",
            description = "Returns a page of products. All parameters are optional: without them you get the "
                    + "first 20 products sorted by name. Sortable properties: `name`, `createdAt`, `updatedAt`.\n\n"
                    + "Example: `GET /api/v1/products?page=0&size=10&sort=name,desc`")
    @Errors(400)
    public PageResponse<ProductDto> list(
            @ParameterObject @PageableDefault(size = 20, sort = "name", direction = Sort.Direction.ASC)
            Pageable pageable) {
        return service.list(Sorts.allow(pageable, Set.of("name", "createdAt", "updatedAt")));
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getProduct", summary = "Get a product",
            description = "Returns one product, including whether the setup wizard has been completed and which "
                    + "environment and tool are its defaults.")
    @Errors(404)
    public ProductDto get(@PathVariable Long id) {
        return service.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createProduct", summary = "Create a product",
            description = "Creates a product, the container for environments, tools, systems, workflows and "
                    + "settings. The name must be unique (case-insensitive). Default settings are created "
                    + "automatically. Start here when setting up Flowark.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "New product", value = ApiExamples.PRODUCT_CREATE))))
    @Errors({400, 409})
    public ProductDto create(@Valid @RequestBody ProductRequest request) {
        return service.create(request);
    }

    @PutMapping("/{id}")
    @Operation(operationId = "updateProduct", summary = "Update a product",
            description = "Replaces the product's name and description. You can also set the default "
                    + "environment and the primary tool (the tool used for the aggregated search link in "
                    + "investigation mode B); both must belong to this product. Send the complete object.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "Set defaults", value = ApiExamples.PRODUCT_UPDATE))))
    @Errors({400, 404, 409})
    public ProductDto update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteProduct", summary = "Delete a product",
            description = "Deletes a product together with its environments, tools and settings. Refused with 409 "
                    + "while the product still has systems or workflows: delete those first.")
    @Errors({404, 409})
    public void delete(@PathVariable Long id) {
        service.delete(id);
    }
}
