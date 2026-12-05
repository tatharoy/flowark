package com.flowark.api.web.controller;

import com.flowark.api.config.doc.ApiExamples;
import com.flowark.api.config.doc.Errors;
import com.flowark.api.service.ProductService;
import com.flowark.api.support.LogText;
import com.flowark.model.product.ProductDto;
import com.flowark.model.product.ProductRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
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
            description = "Returns all products ordered by name, or only those of one organization with "
                    + "`organizationId`. Not paged.\n\nExample: `GET /api/v1/products?organizationId=1`")
    @Errors(404)
    public List<ProductDto> list(@RequestParam(required = false) Long organizationId) {
        log.info("list products (organization {})", organizationId);
        List<ProductDto> products = service.list(organizationId);
        log.debug("listed {} products (organization {})", products.size(), organizationId);
        return products;
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getProduct", summary = "Get a product",
            description = "Returns one product, including whether the setup wizard has been completed and which "
                    + "environment and tool are its defaults.")
    @Errors(404)
    public ProductDto get(@PathVariable Long id) {
        log.info("get product {}", id);
        ProductDto product = service.get(id);
        log.debug("found product {} (setup completed: {})", LogText.safe(product.name()), product.setupCompleted());
        return product;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createProduct", summary = "Create a product",
            description = "Creates a product in an organization (`organizationId`; optional while the deployment "
                    + "has at most one organization). The product holds platforms, systems, workflows and settings "
                    + "and uses some of the organization's environments and tools. The name must be unique "
                    + "(case-insensitive). Default settings are created automatically.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(
                    mediaType = "application/json",
                    examples = @ExampleObject(name = "New product", value = ApiExamples.PRODUCT_CREATE))))
    @Errors({400, 409})
    public ProductDto create(@Valid @RequestBody ProductRequest request) {
        log.info("create new product {} (organization {})", LogText.safe(request.name()), request.organizationId());
        ProductDto created = service.create(request);
        log.info("product {} (id {}) created successfully in organization {}", LogText.safe(created.name()),
                created.id(), created.organizationId());
        return created;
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
        log.info("update product {}", id);
        ProductDto updated = service.update(id, request);
        log.info("product {} (id {}) updated successfully", LogText.safe(updated.name()), id);
        return updated;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "deleteProduct", summary = "Delete a product",
            description = "Deletes a product together with its environments, tools and settings. Refused with 409 "
                    + "while the product still has systems or workflows: delete those first.")
    @Errors({404, 409})
    public void delete(@PathVariable Long id) {
        log.info("delete product {}", id);
        service.delete(id);
        log.info("product {} deleted successfully", id);
    }
}
