package com.flowark.api.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.flowark.api.definition.ProductDefinitionStore;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.configuration.ConfigurationPlan;
import com.flowark.model.enums.ConfigurationMode;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.setup.SetupData;
import com.flowark.model.setup.SetupStateDto;
import com.flowark.model.setup.SetupStepRequest;
import com.flowark.model.setup.ToolSelection;
import com.flowark.model.setup.ValidateToolRequest;
import com.flowark.model.setup.ValidationResultDto;
import com.flowark.model.validation.ValidHttpUrlValidator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The five-step onboarding wizard (Load, Product, Mode, Tools, Summary): progress is saved server-side and applied on
 * completion.
 */
@Service
@Transactional
public class SetupService {

    static final int LAST_STEP = 5;
    /** The modes the wizard may carry; the product's own mode is saved on the product, never by the wizard. */
    private static final java.util.Set<String> MODES = java.util.Set.of("links_only", "ai_assisted");
    private static final String DEFAULT_ENVIRONMENT = "default";

    private final ProductService products;
    private final ProductRepository productRepository;
    private final ProductDefinitionStore definitions;
    private final EnvironmentService environmentService;
    private final JsonSupport json;
    private final ValidHttpUrlValidator urlValidator = new ValidHttpUrlValidator();

    public SetupService(ProductService products, ProductRepository productRepository,
                        ProductDefinitionStore definitions, EnvironmentService environmentService, JsonSupport json) {
        this.products = products;
        this.productRepository = productRepository;
        this.definitions = definitions;
        this.environmentService = environmentService;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public SetupStateDto state(Long productId) {
        Product product = products.require(productId);
        SetupStateDto saved = json.read(product.getSetupState(), SetupStateDto.class);
        if (saved == null) {
            return new SetupStateDto(1, product.isSetupCompleted(),
                    new SetupData(product.getName(), product.getInvestigationModeDefault(), List.of()));
        }
        return new SetupStateDto(saved.currentStep(), product.isSetupCompleted(), saved.data());
    }

    public SetupStateDto saveStep(Long productId, SetupStepRequest request) {
        Product product = products.require(productId);
        for (int step = 1; step <= request.step(); step++) {
            validateStep(step, request.data());
        }
        SetupStateDto next = new SetupStateDto(request.step(), product.isSetupCompleted(), request.data());
        product.setSetupState(json.write(next));
        productRepository.save(product);
        return next;
    }

    public SetupStateDto complete(Long productId) {
        Product product = products.require(productId);
        SetupStateDto saved = json.read(product.getSetupState(), SetupStateDto.class);
        if (saved == null || saved.currentStep() < LAST_STEP || saved.data() == null) {
            throw new BadRequestException("Complete all five wizard steps before finishing");
        }
        SetupData data = saved.data();
        for (int step = 1; step <= LAST_STEP; step++) {
            validateStep(step, data);
        }
        String name = TextSanitizer.clean(data.productName());
        if (productRepository.existsByNameIgnoreCaseAndIdNot(name, productId)) {
            throw new ConflictException("A product named '" + name + "' already exists");
        }
        applyDefinition(productId, name, data);

        List<EnvironmentDto> envs = environmentService.list(productId);
        if (product.getDefaultEnvironmentId() == null) {
            product.setDefaultEnvironmentId(envs.get(0).id());
        }
        product.setSetupCompleted(true);
        SetupStateDto done = new SetupStateDto(LAST_STEP, true, data);
        product.setSetupState(json.write(done));
        productRepository.save(product);
        return done;
    }

    /**
     * The wizard builds a product definition from what it collected and applies it like any other definition: the
     * current definition is exported, the wizard's tools and name are merged in, and the result is applied with
     * mode merge, so everything the wizard does not ask about is left as it was. The investigation mode is one of
     * those things: step 3 saves it on the product, so finishing never puts a product back to another mode.
     */
    private void applyDefinition(Long productId, String name, SetupData data) {
        ObjectNode document = definitions.load(productId);
        document.put("product", name);
        ArrayNode envs = document.withArray("environments");
        if (envs.isEmpty()) {
            envs.addObject().put("name", DEFAULT_ENVIRONMENT);
        }
        ArrayNode toolNodes = document.withArray("tools");
        String firstTool = null;
        for (ToolSelection selection : data.tools()) {
            String toolName = TextSanitizer.clean(selection.name());
            ObjectNode tool = findByName(toolNodes, toolName);
            if (tool == null) {
                tool = toolNodes.addObject();
                tool.put("name", toolName);
                tool.put("category", "logging");
            }
            if (selection.category() != null) {
                tool.put("category", selection.category().value());
            }
            tool.put("vendor", selection.vendor().trim());
            // The default address covers every environment; addresses already set per environment are kept.
            tool.put("baseUrl", selection.baseUrl().trim());
            if (firstTool == null) {
                firstTool = toolName;
            }
        }
        if (!document.has("defaultToolId") && firstTool != null) {
            document.put("defaultTool", firstTool);
        }
        ConfigurationPlan plan = definitions.save(productId, document, ConfigurationMode.MERGE, false, false);
        if (!plan.valid()) {
            throw new BadRequestException("The wizard data could not be applied", plan.errors().stream()
                    .map(e -> new FieldErrorDetail(e.pointer(), e.message())).toList());
        }
    }

    private static ObjectNode findByName(ArrayNode nodes, String name) {
        for (JsonNode node : nodes) {
            if (node.get("name").asText().equalsIgnoreCase(name)) {
                return (ObjectNode) node;
            }
        }
        return null;
    }

    /**
     * Format-only check. Flowark is read-only and never calls the tools it links to, so connectivity is not
     * tested here; this also keeps the endpoint from being used to probe internal hosts.
     */
    @Transactional(readOnly = true)
    public ValidationResultDto validateTool(Long productId, ValidateToolRequest request) {
        products.require(productId);
        boolean valid = urlValidator.isValid(request.baseUrl(), null);
        return new ValidationResultDto(valid, valid
                ? "The URL format is valid. Connectivity is not tested because Flowark never calls your tools."
                : "Enter an absolute http or https URL");
    }

    private void validateStep(int step, SetupData data) {
        List<FieldErrorDetail> problems = new ArrayList<>();
        switch (step) {
            case 1 -> { } // loading a product definition collects nothing
            case 2 -> {
                if (TextSanitizer.clean(data.productName()) == null) {
                    problems.add(new FieldErrorDetail("productName", "Product name is required"));
                }
            }
            case 3 -> {
                if (data.defaultMode() != null && !data.defaultMode().isBlank() && !MODES.contains(data.defaultMode())) {
                    problems.add(new FieldErrorDetail("defaultMode", "The mode must be ai_assisted or links_only"));
                }
            }
            case 4 -> validateTools(data, problems);
            default -> { } // step 5 (summary and review) collects nothing; attributes are saved on the objects
        }
        if (!problems.isEmpty()) {
            throw new BadRequestException("Wizard step " + step + " is incomplete", problems);
        }
    }

    private void validateTools(SetupData data, List<FieldErrorDetail> problems) {
        if (data.tools() == null || data.tools().isEmpty()) {
            problems.add(new FieldErrorDetail("tools", "Register at least one tool"));
            return;
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < data.tools().size(); i++) {
            ToolSelection tool = data.tools().get(i);
            String name = TextSanitizer.clean(tool.name());
            if (name == null) {
                problems.add(new FieldErrorDetail("tools[" + i + "].name", "Tool name is required"));
            } else if (!names.add(name.toLowerCase(Locale.ROOT))) {
                problems.add(new FieldErrorDetail("tools[" + i + "].name", "Tool names must be unique"));
            }
            if (tool.vendor() == null || tool.vendor().isBlank()) {
                problems.add(new FieldErrorDetail("tools[" + i + "].vendor", "Vendor is required"));
            }
            if (tool.baseUrl() == null || tool.baseUrl().isBlank() || !urlValidator.isValid(tool.baseUrl(), null)) {
                problems.add(new FieldErrorDetail("tools[" + i + "].baseUrl", "A valid http or https URL is required"));
            }
        }
    }
}
