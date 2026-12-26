package com.flowark.api.service;

import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.config.AgentProperties;
import com.flowark.api.domain.model.Product;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.service.ConnectorService.SearchOutcome;
import com.flowark.model.attributes.AttributeCheckItem;
import com.flowark.model.attributes.AttributeCheckRequest;
import com.flowark.model.attributes.AttributeCheckResult;
import com.flowark.model.attributes.SystemAttributeView;
import com.flowark.model.attributes.ToolQuery;
import com.flowark.model.enums.AttributeCheckStatus;
import com.flowark.model.enums.LinkKind;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * "Check all systems": runs the log search Flowark builds from a system's attributes through the tool's read-only
 * connector and says whether it found anything, so wrong field names or values show without pasting a sample log per
 * system. It reads (one row at most per tool), makes no model call and stores nothing; only counts are returned.
 */
@Service
public class AttributeCheckService {

    /** The vendors Flowark has a read adapter for in 1.0.0; every other tool stays links-only. */
    static final Set<String> READABLE_VENDORS = Set.of("dynatrace", "datadog", "splunk");
    static final int DEFAULT_WINDOW_MINUTES = 1440;
    private static final String LINKS_ONLY = "links_only";

    private final ProductService products;
    private final AttributesService attributes;
    private final ToolCatalog tools;
    private final ConnectorService connectors;
    private final AiModelSettingsService ai;
    private final AgentProperties agent;

    public AttributeCheckService(ProductService products, AttributesService attributes, ToolCatalog tools,
                                 ConnectorService connectors, AiModelSettingsService ai, AgentProperties agent) {
        this.products = products;
        this.attributes = attributes;
        this.tools = tools;
        this.connectors = connectors;
        this.ai = ai;
        this.agent = agent;
    }

    /**
     * Not transactional on purpose: each service it calls reads in its own transaction, and a system that is not deployed
     * in the environment is an answer here, not an error. A transaction of its own around those calls would be marked
     * rollback-only by the 400 they throw, and turn the answer into a 500 when it commits.
     */
    public AttributeCheckResult check(Long productId, Long systemId, AttributeCheckRequest request) {
        Product product = products.require(productId);
        int minutes = request.windowMinutes() == null ? DEFAULT_WINDOW_MINUTES : request.windowMinutes();
        SystemAttributeView view;
        try {
            view = attributes.systemView(productId, systemId, request.environmentId(), request.region(), null, null,
                    null, null);
        } catch (BadRequestException e) {
            // not deployed in the environment, or a region that is not one of its platform's: nothing to check
            String name = attributes.systemName(productId, systemId);
            return new AttributeCheckResult(systemId, name, request.environmentId(), minutes, e.getMessage(), List.of());
        }
        List<ToolQuery> searches = view.queries().stream().filter(q -> q.kind() == LinkKind.LOG_SEARCH).toList();
        String name = attributes.systemName(productId, systemId);
        if (searches.isEmpty()) {
            return new AttributeCheckResult(systemId, name, request.environmentId(), minutes,
                    "No log tool covers this system, so there is no search to check", List.of());
        }
        String blocked = blocked(product, request.environmentId());
        Instant to = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        Instant from = to.minus(minutes, ChronoUnit.MINUTES);
        List<AttributeCheckItem> checks = new ArrayList<>();
        for (ToolQuery search : searches) {
            Tool tool = tools.find(productId, search.toolId()).orElse(null);
            String vendor = tool == null || tool.getVendor() == null ? null : tool.getVendor().toLowerCase(Locale.ROOT);
            checks.add(one(product, search, vendor, blocked, from, to));
        }
        return new AttributeCheckResult(systemId, name, request.environmentId(), minutes, null, checks);
    }

    /** Why nothing may be read for this product and environment at all, or null. */
    private String blocked(Product product, Long environmentId) {
        if (LINKS_ONLY.equals(product.getInvestigationModeDefault())) {
            return "The product is in Links-Only mode: Flowark reads no tool. Switch it to AI Assisted in Setup";
        }
        if (!agent.configured()) {
            return "The agent service is not set up (FLOWARK_AGENT_URL is empty), so Flowark cannot read the tool";
        }
        if (!ai.isEnabled(product.getOrganizationId(), environmentId)) {
            return "Reading is switched off for this environment (Settings, AI model)";
        }
        return null;
    }

    private AttributeCheckItem one(Product product, ToolQuery search, String vendor, String blocked, Instant from,
                                   Instant to) {
        String query = search.query() == null || search.query().isBlank() ? null : search.query();
        if (query == null || search.missing() != null) {
            String why = search.detail() != null ? search.detail() : "Flowark could not build a search for this tool";
            return notChecked(search, vendor, query, why);
        }
        if (search.warnings() != null && search.warnings().stream().anyMatch(w -> w.startsWith("Unresolved"))) {
            return notChecked(search, vendor, query, String.join(". ", search.warnings()));
        }
        if (blocked != null) {
            return notChecked(search, vendor, query, blocked);
        }
        if (vendor == null || !READABLE_VENDORS.contains(vendor)) {
            return notChecked(search, vendor, query, "Flowark reads only Dynatrace, Datadog and Splunk; "
                    + search.toolName() + " stays links-only");
        }
        SearchOutcome outcome = connectors.search(product.getOrganizationId(), search.toolId(), query, from, to);
        if (!outcome.ran()) {
            return notChecked(search, vendor, query, outcome.message());
        }
        if (!outcome.ok()) {
            return new AttributeCheckItem(search.toolId(), search.toolName(), vendor, AttributeCheckStatus.FAILED, null,
                    query, outcome.message(), outcome.durationMs());
        }
        int rows = outcome.rows() == null ? 0 : outcome.rows();
        Integer count = outcome.matches() != null ? outcome.matches() : Integer.valueOf(rows);
        AttributeCheckStatus status = rows > 0 || count > 0 ? AttributeCheckStatus.FOUND : AttributeCheckStatus.NONE;
        return new AttributeCheckItem(search.toolId(), search.toolName(), vendor, status, count, query,
                outcome.message(), outcome.durationMs());
    }

    private static AttributeCheckItem notChecked(ToolQuery search, String vendor, String query, String why) {
        return new AttributeCheckItem(search.toolId(), search.toolName(), vendor, AttributeCheckStatus.NOT_CHECKED, null,
                query, why, null);
    }
}
