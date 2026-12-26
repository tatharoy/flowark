package com.flowark.api.service;

import com.flowark.api.agent.AgentClient;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.catalog.PlatformCatalog;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.config.AgentProperties;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Platform;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.SystemEntity;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.SystemRepository;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AttributesAssistMessages.AssistChange;
import com.flowark.model.agent.AttributesAssistMessages.AssistDetected;
import com.flowark.model.agent.AttributesAssistMessages.AssistNamed;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistRequest;
import com.flowark.model.agent.AttributesAssistMessages.AttributesAssistTurn;
import com.flowark.model.attributes.AssistedChange;
import com.flowark.model.attributes.AttributeAssistRequest;
import com.flowark.model.attributes.AttributeAssistResult;
import com.flowark.model.attributes.AttributeChange;
import com.flowark.model.attributes.LogSampleRequest;
import com.flowark.model.context.AttributeEntry;
import com.flowark.model.context.AttributeField;
import com.flowark.model.enums.AttributeRole;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/**
 * The attributes assistant: a pasted log sample, the product's environments, tools, platforms and systems and the
 * questions answered so far go to the agent service, which asks a small model once. The answer is a question or a
 * proposal of attribute changes for every platform and system, which the user reviews and saves with the existing
 * changes endpoint. Nothing is saved here and no tool is read. Gated like Ask: AI Assisted product, agent service set
 * up, reading on for the environment, spend cap not reached; the turn's cost is added to the month's spend.
 *
 * <p>Not transactional on purpose: each catalog and service it calls reads in its own transaction, and the agent call
 * can take a while.</p>
 */
@Service
public class AttributeAssistService {

    static final String QUESTION = "question";
    static final String PROPOSAL = "proposal";
    static final String UNAVAILABLE = "unavailable";
    private static final String LINKS_ONLY = "links_only";
    private static final int MAX_FIELDS = 50;

    private final ProductService products;
    private final EnvironmentCatalog environments;
    private final ToolCatalog tools;
    private final PlatformCatalog platforms;
    private final SystemRepository systems;
    private final AttributeSupport attributes;
    private final AttributesService detection;
    private final AiModelSettingsService ai;
    private final AgentProperties agentProperties;
    private final AgentClient agent;

    public AttributeAssistService(ProductService products, EnvironmentCatalog environments, ToolCatalog tools,
                                  PlatformCatalog platforms, SystemRepository systems, AttributeSupport attributes,
                                  AttributesService detection, AiModelSettingsService ai, AgentProperties agentProperties,
                                  AgentClient agent) {
        this.products = products;
        this.environments = environments;
        this.tools = tools;
        this.platforms = platforms;
        this.systems = systems;
        this.attributes = attributes;
        this.detection = detection;
        this.ai = ai;
        this.agentProperties = agentProperties;
        this.agent = agent;
    }

    public AttributeAssistResult assist(Long productId, AttributeAssistRequest request) {
        Product product = products.require(productId);
        // the rule-based reading of the sample: the model's starting point, and the check that ids are the product's
        List<AssistDetected> detected = detection.detect(productId, new LogSampleRequest(request.sample(),
                request.systemId(), null, request.toolId(), request.environmentId(), null)).fields().stream()
                .filter(f -> !"ignored".equals(f.confidence()))
                .map(f -> new AssistDetected(f.name(), f.value(), f.role() == null ? null : f.role().value(),
                        f.targetType(), f.targetName()))
                .toList();
        String blocked = blocked(product, request.environmentId());
        if (blocked != null) {
            return unavailable(blocked, null);
        }
        List<Environment> envs = environments.list(productId);
        List<Tool> productTools = tools.list(productId);
        List<Platform> productPlatforms = platforms.list(productId);
        List<SystemEntity> productSystems = systems.findByProductId(productId);
        Map<Long, String> envNames = envs.stream().collect(Collectors.toMap(Environment::getId, Environment::getName));
        AttributesAssistRequest call = new AttributesAssistRequest(AgentEnums.VERSION, "attr-" + UUID.randomUUID(), null,
                request.sample(), request.environmentId(), request.systemId(), request.toolId(),
                envs.stream().map(e -> named(e.getId(), e.getName(), null, null, null, e.getAttributes(), envNames))
                        .toList(),
                productTools.stream().map(t -> named(t.getId(), t.getName(),
                        t.getCategory() == null ? null : t.getCategory().value(), t.getVendor(), null, null,
                        envNames)).toList(),
                productPlatforms.stream().map(p -> named(p.getId(), p.getName(), p.getType(), null, null,
                        p.getAttributes(), envNames)).toList(),
                productSystems.stream().map(s -> named(s.getId(), s.getName(), s.getType(), null, s.getPlatformId(),
                        s.getAttributes(), envNames)).toList(),
                detected, request.history() == null ? List.of() : request.history());
        AttributesAssistTurn turn;
        try {
            turn = agent.assistAttributes(call);
        } catch (AgentUnavailableException e) {
            return unavailable("The agent service could not answer: " + e.getMessage(), null);
        }
        Double cost = turn.usage() == null || turn.usage().cost() == null ? null : turn.usage().cost().amount();
        if (cost != null) {
            ai.addSpend(product.getOrganizationId(), BigDecimal.valueOf(cost));
        }
        if (turn.error() != null) {
            String message = "no_model".equals(turn.error().code())
                    ? "No AI model is set up for the agent service, so the assistant cannot answer. Use Find the fields "
                    + "instead."
                    : turn.error().message();
            return unavailable(message, cost);
        }
        List<String> understood = turn.understood() == null ? List.of() : turn.understood();
        if (turn.question() != null && turn.proposal() == null) {
            return new AttributeAssistResult(QUESTION, understood, turn.question(), List.of(), List.of(), null, cost);
        }
        Names names = new Names(product, envNames, productPlatforms, productSystems);
        List<AssistedChange> changes = new ArrayList<>();
        List<String> skipped = new ArrayList<>(turn.proposal() == null || turn.proposal().skipped() == null
                ? List.of() : turn.proposal().skipped());
        for (AssistChange c : turn.proposal() == null || turn.proposal().changes() == null
                ? List.<AssistChange>of() : turn.proposal().changes()) {
            String owner = names.owner(c);
            if (owner == null) {
                continue; // not an object of this product: never saved anywhere else
            }
            Long ownerId = "product".equals(c.ownerType()) ? productId : c.ownerId();
            AttributeChange change = new AttributeChange("set", c.ownerType(), ownerId, c.toolId() == null ? "any" : "tool",
                    c.toolId(), null, c.name(), c.value(), role(c.role()), c.environmentId(), null);
            changes.add(new AssistedChange(change, owner, c.environmentId() == null ? null : envNames.get(c.environmentId())));
        }
        return new AttributeAssistResult(PROPOSAL, understood, null, changes, skipped, null, cost);
    }

    /** Why the assistant may not run for this product and environment, or null. */
    private String blocked(Product product, Long environmentId) {
        if (LINKS_ONLY.equals(product.getInvestigationModeDefault())) {
            return "The product is in Links-Only mode, so no AI is used. Use Find the fields instead, or switch it to AI "
                    + "Assisted in Setup";
        }
        if (!agentProperties.configured()) {
            return "The agent service is not set up (FLOWARK_AGENT_URL is empty). Use Find the fields instead";
        }
        if (!ai.isEnabled(product.getOrganizationId(), environmentId)) {
            return "AI is switched off for this environment (Settings, AI model). Use Find the fields instead";
        }
        if (ai.capReached(product.getOrganizationId())) {
            return "This month's AI spend cap is reached (Settings, AI model). Use Find the fields instead";
        }
        return null;
    }

    private static AttributeAssistResult unavailable(String message, Double cost) {
        return new AttributeAssistResult(UNAVAILABLE, List.of(), null, List.of(), List.of(), message, cost);
    }

    private AssistNamed named(Long id, String name, String kind, String vendor, Long platformId, String stored,
                              Map<Long, String> envNames) {
        List<String> fields = new ArrayList<>();
        for (AttributeEntry entry : stored == null ? List.<AttributeEntry>of() : attributes.read(stored)) {
            for (AttributeField f : entry.fields() == null ? List.<AttributeField>of() : entry.fields()) {
                if (fields.size() < MAX_FIELDS) {
                    String env = f.environmentId() == null ? "" : "@" + envNames.getOrDefault(f.environmentId(), "?");
                    fields.add(f.name() + "=" + f.value() + env);
                }
            }
        }
        return new AssistNamed(id, name, kind, vendor, platformId, fields.isEmpty() ? null : fields);
    }

    private static AttributeRole role(String value) {
        if (value == null) {
            return null;
        }
        try {
            return AttributeRole.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return AttributeRole.OTHER;
        }
    }

    /** The names of the product's objects, to show a change by, and the check that a change names one of them. */
    private record Names(Product product, Map<Long, String> environments, Map<Long, String> platforms,
                         Map<Long, String> systems) {

        Names(Product product, Map<Long, String> environments, List<Platform> platforms, List<SystemEntity> systems) {
            this(product, environments, platforms.stream().collect(Collectors.toMap(Platform::getId, Platform::getName)),
                    systems.stream().collect(Collectors.toMap(SystemEntity::getId, SystemEntity::getName,
                            (a, b) -> a)));
        }

        String owner(AssistChange c) {
            if (c.environmentId() != null && !environments.containsKey(c.environmentId())) {
                return null;
            }
            Function<Map<Long, String>, String> of = m -> c.ownerId() == null ? null : m.get(c.ownerId());
            return switch (c.ownerType() == null ? "" : c.ownerType()) {
                case "product" -> product.getName();
                case "environment" -> of.apply(environments);
                case "platform" -> of.apply(platforms);
                case "system" -> of.apply(systems);
                default -> null;
            };
        }
    }
}
