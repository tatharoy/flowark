package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.ProductSettings;
import com.flowark.api.domain.repository.ProductRepository;
import com.flowark.api.domain.repository.ProductSettingsRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.support.SecretCipher;
import com.flowark.api.support.TextSanitizer;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ConflictException;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.enums.ThemeMode;
import com.flowark.model.settings.AdvancedSettings;
import com.flowark.model.settings.AnalysisSettings;
import com.flowark.model.settings.EssentialSettings;
import com.flowark.model.validation.ValidHttpUrlValidator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Settings in three tiers: essential, analysis and advanced. */
@Service
@Transactional
public class SettingsService {

    private static final java.util.regex.Pattern EMAIL = java.util.regex.Pattern.compile("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() { };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };
    private static final int MAX_PII_PATTERNS = 50;
    private static final int MIN_API_KEY_LENGTH = 8;

    private final ProductService products;
    private final ProductRepository productRepository;
    private final ProductSettingsRepository settings;
    private final JsonSupport json;
    private final SecretCipher cipher;
    private final ValidHttpUrlValidator urlValidator = new ValidHttpUrlValidator();

    public SettingsService(ProductService products, ProductRepository productRepository,
                           ProductSettingsRepository settings, JsonSupport json, SecretCipher cipher) {
        this.products = products;
        this.productRepository = productRepository;
        this.settings = settings;
        this.json = json;
        this.cipher = cipher;
    }

    public EssentialSettings essential(Long productId) {
        Product product = products.require(productId);
        ProductSettings s = load(productId);
        List<String> teams = json.read(s.getTeams(), STRING_LIST);
        Map<String, String> emails = json.read(s.getTeamEmails(), STRING_MAP);
        return new EssentialSettings(product.getName(), teams == null ? List.of() : teams, s.getTheme(),
                emails == null ? Map.of() : emails);
    }

    public EssentialSettings updateEssential(Long productId, EssentialSettings request) {
        Product product = products.require(productId);
        String name = TextSanitizer.clean(request.productName());
        if (name == null) {
            throw new BadRequestException("Product name must not be blank");
        }
        if (productRepository.existsByNameIgnoreCaseAndIdNot(name, productId)) {
            throw new ConflictException("A product named '" + name + "' already exists");
        }
        product.setName(name);
        productRepository.save(product);
        ProductSettings s = load(productId);
        LinkedHashSet<String> teams = new LinkedHashSet<>();
        if (request.teams() != null) {
            request.teams().stream().map(TextSanitizer::clean).filter(t -> t != null).forEach(teams::add);
        }
        s.setTeams(json.write(List.copyOf(teams)));
        s.setTeamEmails(json.write(cleanEmails(request.teamEmails(), teams)));
        s.setTheme(request.theme() == null ? ThemeMode.SYSTEM : request.theme());
        settings.save(s);
        return essential(productId);
    }

    /** Keeps an e-mail only for teams that exist, and rejects values that are not e-mail addresses. */
    private static Map<String, String> cleanEmails(Map<String, String> requested, java.util.Set<String> teams) {
        Map<String, String> clean = new java.util.LinkedHashMap<>();
        if (requested == null) {
            return clean;
        }
        List<FieldErrorDetail> problems = new ArrayList<>();
        requested.forEach((team, raw) -> {
            String name = TextSanitizer.clean(team);
            String email = TextSanitizer.clean(raw);
            if (name == null || email == null || !teams.contains(name)) {
                return;
            }
            if (!EMAIL.matcher(email).matches()) {
                problems.add(new FieldErrorDetail("teamEmails." + name, "Enter a valid e-mail address"));
            } else {
                clean.put(name, email);
            }
        });
        if (!problems.isEmpty()) {
            throw new BadRequestException("A team e-mail is not valid", problems);
        }
        return clean;
    }

    public AnalysisSettings analysis(Long productId) {
        products.require(productId);
        ProductSettings s = load(productId);
        List<String> patterns = json.read(s.getPiiPatterns(), STRING_LIST);
        Map<String, String> connectors = json.read(s.getConnectorConfig(), STRING_MAP);
        return new AnalysisSettings(s.isPiiMaskingEnabled(), patterns == null ? List.of() : patterns,
                connectors == null ? Map.of() : connectors);
    }

    public AnalysisSettings updateAnalysis(Long productId, AnalysisSettings request) {
        products.require(productId);
        List<FieldErrorDetail> problems = new ArrayList<>();
        List<String> patterns = request.piiPatterns() == null ? List.of() : request.piiPatterns();
        if (patterns.size() > MAX_PII_PATTERNS) {
            problems.add(new FieldErrorDetail("piiPatterns", "At most " + MAX_PII_PATTERNS + " patterns are allowed"));
        }
        for (int i = 0; i < patterns.size(); i++) {
            try {
                Pattern.compile(patterns.get(i));
            } catch (PatternSyntaxException e) {
                problems.add(new FieldErrorDetail("piiPatterns[" + i + "]", "Not a valid regular expression"));
            }
        }
        Map<String, String> connectors = new LinkedHashMap<>();
        if (request.connectorConfig() != null) {
            request.connectorConfig().forEach((key, value) -> {
                String cleanKey = TextSanitizer.clean(key);
                if (cleanKey == null) {
                    problems.add(new FieldErrorDetail("connectorConfig", "Connector setting names must not be blank"));
                    return;
                }
                if (cleanKey.toLowerCase().endsWith("url") && value != null && !value.isBlank()
                        && !urlValidator.isValid(value, null)) {
                    problems.add(new FieldErrorDetail("connectorConfig." + cleanKey, "Must be an http or https URL"));
                }
                connectors.put(cleanKey, value == null ? "" : value.trim());
            });
        }
        if (!problems.isEmpty()) {
            throw new BadRequestException("Analysis settings are invalid", problems);
        }
        ProductSettings s = load(productId);
        s.setPiiMaskingEnabled(request.piiMaskingEnabled());
        s.setPiiPatterns(json.write(patterns));
        s.setConnectorConfig(json.write(connectors));
        settings.save(s);
        return analysis(productId);
    }

    public AdvancedSettings advanced(Long productId) {
        products.require(productId);
        ProductSettings s = load(productId);
        return new AdvancedSettings(s.getAiProvider(), s.getAiModel(), null, s.getAiApiKeyEncrypted() != null,
                s.getDataRetentionDays(), s.getCanvasEdgeStyle(), s.getCanvasArrowSize(), s.getCanvasLayout());
    }

    public AdvancedSettings updateAdvanced(Long productId, AdvancedSettings request) {
        products.require(productId);
        ProductSettings s = load(productId);
        String key = request.aiApiKey() == null || request.aiApiKey().isBlank() ? null : request.aiApiKey().trim();
        if (key != null && (key.length() < MIN_API_KEY_LENGTH || key.chars().anyMatch(Character::isWhitespace))) {
            throw new BadRequestException("The API key must be at least " + MIN_API_KEY_LENGTH
                    + " characters and contain no spaces",
                    List.of(new FieldErrorDetail("aiApiKey", "Invalid API key format")));
        }
        if ("none".equals(request.aiProvider())) {
            s.setAiApiKeyEncrypted(null);
            s.setAiModel(null);
        } else {
            if (key == null && s.getAiApiKeyEncrypted() == null) {
                throw new BadRequestException("An API key is required when an AI provider is selected",
                        List.of(new FieldErrorDetail("aiApiKey", "Required for provider " + request.aiProvider())));
            }
            if (key != null) {
                s.setAiApiKeyEncrypted(cipher.encrypt(key));
            }
            s.setAiModel(TextSanitizer.clean(request.aiModel()));
        }
        s.setAiProvider(request.aiProvider());
        s.setDataRetentionDays(request.dataRetentionDays() == null ? 90 : request.dataRetentionDays());
        s.setCanvasEdgeStyle(request.canvasEdgeStyle() == null ? "bezier" : request.canvasEdgeStyle());
        s.setCanvasArrowSize(request.canvasArrowSize() == null ? "md" : request.canvasArrowSize());
        s.setCanvasLayout(request.canvasLayout() == null ? "horizontal" : request.canvasLayout());
        settings.save(s);
        return advanced(productId);
    }

    private ProductSettings load(Long productId) {
        return settings.findByProductId(productId).orElseGet(() -> {
            ProductSettings created = new ProductSettings();
            created.setProductId(productId);
            return settings.save(created);
        });
    }
}
