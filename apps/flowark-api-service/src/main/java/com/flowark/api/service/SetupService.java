package com.flowark.api.service;

import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.ToolRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.enums.ToolCategory;
import com.flowark.model.environment.EnvironmentDto;
import com.flowark.model.setup.LogSchemaEntry;
import com.flowark.model.setup.SetupData;
import com.flowark.model.setup.SetupStateDto;
import com.flowark.model.setup.SetupStepRequest;
import com.flowark.model.setup.ToolSelection;
import com.flowark.model.setup.ValidateToolRequest;
import com.flowark.model.setup.ValidationResultDto;
import com.flowark.model.tool.ToolEnvironmentDto;
import com.flowark.model.tool.ToolRequest;
import com.flowark.model.validation.ValidHttpUrlValidator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The five-step onboarding wizard: progress is saved server-side and applied on completion. */
@Service
@Transactional
public class SetupService {

    static final int LAST_STEP = 5;
    private static final String LINKS_ONLY = "links_only";
    private static final String DEFAULT_ENVIRONMENT = "default";

    private final ProductService products;
    private final ProductRepository productRepository;
    private final ToolRepository tools;
    private final ToolService toolService;
    private final EnvironmentService environmentService;
    private final JsonSupport json;
    private final ValidHttpUrlValidator urlValidator = new ValidHttpUrlValidator();

    public SetupService(ProductService products, ProductRepository productRepository, ToolRepository tools,
                        ToolService toolService, EnvironmentService environmentService, JsonSupport json) {
        this.products = products;
        this.productRepository = productRepository;
        this.tools = tools;
        this.toolService = toolService;
        this.environmentService = environmentService;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public SetupStateDto state(Long productId) {
        Product product = products.require(productId);
        SetupStateDto saved = json.read(product.getSetupState(), SetupStateDto.class);
        if (saved == null) {
            return new SetupStateDto(1, product.isSetupCompleted(),
                    new SetupData(product.getName(), LINKS_ONLY, List.of(), List.of()));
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
        product.setName(name);
        product.setInvestigationModeDefault(data.defaultMode());

        List<EnvironmentDto> existingEnvs = environmentService.list(productId);
        List<Long> envIds = existingEnvs.isEmpty()
                ? List.of(environmentService.findOrCreate(productId, DEFAULT_ENVIRONMENT).getId())
                : existingEnvs.stream().map(EnvironmentDto::id).toList();
        Long firstToolId = null;
        for (ToolSelection selection : data.tools()) {
            String toolName = TextSanitizer.clean(selection.name());
            LogSchemaEntry schema = data.logSchema().stream()
                    .filter(s -> s.toolName().trim().equalsIgnoreCase(toolName)).findFirst().orElseThrow();
            List<ToolEnvironmentDto> toolEnvs = envIds.stream()
                    .map(id -> new ToolEnvironmentDto(id, selection.baseUrl().trim())).toList();
            ToolRequest request = new ToolRequest(toolName, ToolCategory.LOGGING, selection.vendor(), null,
                    TextSanitizer.clean(schema.identifierField()), TextSanitizer.clean(schema.logIndex()), null, null,
                    toolEnvs);
            Optional<Tool> existing = tools.findByProductIdAndNameIgnoreCase(productId, toolName);
            Long toolId = existing.isPresent()
                    ? toolService.update(productId, existing.get().getId(), request).id()
                    : toolService.create(productId, request).id();
            if (firstToolId == null) {
                firstToolId = toolId;
            }
        }
        if (product.getPrimaryToolId() == null || tools.findByIdAndProductId(product.getPrimaryToolId(), productId).isEmpty()) {
            product.setPrimaryToolId(firstToolId);
        }
        if (product.getDefaultEnvironmentId() == null) {
            product.setDefaultEnvironmentId(envIds.get(0));
        }
        product.setSetupCompleted(true);
        SetupStateDto done = new SetupStateDto(LAST_STEP, true, data);
        product.setSetupState(json.write(done));
        productRepository.save(product);
        return done;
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
            case 1 -> {
                if (TextSanitizer.clean(data.productName()) == null) {
                    problems.add(new FieldErrorDetail("productName", "Product name is required"));
                }
            }
            case 2 -> {
                if (!LINKS_ONLY.equals(data.defaultMode())) {
                    problems.add(new FieldErrorDetail("defaultMode", "Only links_only is available in this release"));
                }
            }
            case 3 -> validateTools(data, problems);
            case 4 -> validateLogSchema(data, problems);
            default -> { }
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
            if (tool.vendor() == null) {
                problems.add(new FieldErrorDetail("tools[" + i + "].vendor", "Vendor is required"));
            }
            if (tool.baseUrl() == null || tool.baseUrl().isBlank() || !urlValidator.isValid(tool.baseUrl(), null)) {
                problems.add(new FieldErrorDetail("tools[" + i + "].baseUrl", "A valid http or https URL is required"));
            }
        }
    }

    private void validateLogSchema(SetupData data, List<FieldErrorDetail> problems) {
        if (data.tools() == null || data.tools().isEmpty()) {
            return;
        }
        List<LogSchemaEntry> schema = data.logSchema() == null ? List.of() : data.logSchema();
        for (ToolSelection tool : data.tools()) {
            String toolName = TextSanitizer.clean(tool.name());
            boolean mapped = toolName != null && schema.stream().anyMatch(s -> s.toolName() != null
                    && s.toolName().trim().equalsIgnoreCase(toolName)
                    && TextSanitizer.clean(s.identifierField()) != null);
            if (!mapped) {
                problems.add(new FieldErrorDetail("logSchema", "Define the identifier field for tool " + toolName));
            }
        }
    }
}
