package com.flowark.api.service;

import com.flowark.api.agent.AgentClient;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.agent.QueryRefusedException;
import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.config.AgentProperties;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.model.Product;
import com.flowark.api.support.QueryBlanks;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ServiceUnavailableException;
import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentCommon.Window;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AskRequest;
import com.flowark.model.agent.QueryMessages.QueryConvertRequest;
import com.flowark.model.agent.QueryMessages.QuerySystem;
import com.flowark.model.agent.QueryMessages.QueryTestRequest;
import com.flowark.model.agent.QueryMessages.SavedQuery;
import com.flowark.model.prompt.PromptConversion;
import com.flowark.model.prompt.PromptConvertRequest;
import com.flowark.model.prompt.PromptDto;
import com.flowark.model.prompt.PromptTestRequest;
import com.flowark.model.prompt.PromptTestResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/**
 * The query behind a prompt: fills its blanks, and has the agent service check, describe or run it. Not transactional on
 * purpose, so no database connection is held while the agent service reads the tool.
 */
@Service
public class PromptRunService {

    /** Limits of the agent contract (run.schema.json and queries.schema.json). */
    private static final int MAX_FILLED_QUERY = 20_000;
    private static final int MAX_PROBLEM = 500;

    private final ProductService products;
    private final PromptService prompts;
    private final DynatraceLogs logs;
    private final ConnectorResolver connectors;
    private final EnvironmentCatalog environments;
    private final AiModelSettingsService ai;
    private final AgentProperties properties;
    private final AgentClient agent;
    private final Clock clock;

    public PromptRunService(ProductService products, PromptService prompts, DynatraceLogs logs,
                            ConnectorResolver connectors, EnvironmentCatalog environments, AiModelSettingsService ai,
                            AgentProperties properties, AgentClient agent, Clock clock) {
        this.products = products;
        this.prompts = prompts;
        this.logs = logs;
        this.connectors = connectors;
        this.environments = environments;
        this.ai = ai;
        this.properties = properties;
        this.agent = agent;
        this.clock = clock;
    }

    /** Has the query run once and described. Nothing is saved. */
    public PromptConversion convert(Long productId, PromptConvertRequest request) {
        Product product = products.require(productId);
        String query = checkedQuery(request.tool(), request.query());
        Environment env = environment(product, request.environmentId());
        Connector connector = connector(product, env);
        if (ai.capReached(product.getOrganizationId())) {
            throw new ServiceUnavailableException("The monthly AI spend cap is reached");
        }
        List<QuerySystem> systems = logs.systems(productId, env.getId()).stream()
                .filter(DynatraceLogs.SystemService::application)
                .map(s -> new QuerySystem(s.name(), s.serviceName())).toList();
        try {
            return agent.convertQuery(new QueryConvertRequest(AgentEnums.VERSION, connector.tool(), query, connector,
                    lastHour(), systems, request.choices(), request.again()));
        } catch (QueryRefusedException e) {
            throw new BadRequestException(e.getMessage());
        } catch (AgentUnavailableException e) {
            throw new ServiceUnavailableException(e.getMessage());
        }
    }

    /** Runs the query once with the given values and returns counts only. */
    public PromptTestResult test(Long productId, PromptTestRequest request) {
        Product product = products.require(productId);
        String query = checkedQuery(request.tool(), request.query());
        Environment env = environment(product, request.environmentId());
        Connector connector = connector(product, env);
        Filled filled = fill(productId, env.getId(), query, request.values(), null, null);
        if (filled.problem() != null) {
            throw new BadRequestException(filled.problem());
        }
        try {
            return agent.testQuery(new QueryTestRequest(AgentEnums.VERSION, connector.tool(), filled.query(), connector,
                    lastHour()));
        } catch (QueryRefusedException e) {
            throw new BadRequestException(e.getMessage());
        } catch (AgentUnavailableException e) {
            throw new ServiceUnavailableException(e.getMessage());
        }
    }

    /**
     * The stored query of the prompt a question came from, filled in; null when the question names no prompt or the
     * prompt has no query. A value that is missing is not an error: the query carries the sentence to answer with.
     */
    public SavedQuery savedQuery(Long productId, Long environmentId, AskRequest request) {
        if (request.promptKey() == null) {
            return null;
        }
        PromptDto prompt = prompts.get(productId, request.promptKey());
        if (prompt.query() == null) {
            return null;
        }
        Filled filled = fill(productId, environmentId, prompt.query(), request.promptValues(), request.systemId(),
                request.identifier());
        List<String> tools = logs.toolNames(productId);
        String tool = tools.stream().findFirst().orElse(PromptService.TOOL);
        String problem = tools.isEmpty() ? "This product has no Dynatrace log search, so the saved query cannot run."
                : filled.problem();
        if (problem != null && problem.length() > MAX_PROBLEM) {
            problem = problem.substring(0, MAX_PROBLEM);
        }
        return new SavedQuery(prompt.key(), prompt.name(), tool, problem == null ? filled.query() : prompt.query(),
                filled.systemId(), filled.systemName(), filled.identifier(), problem);
    }

    private record Filled(String query, Long systemId, String systemName, String identifier,
                          String problem) {
    }

    private Filled fill(Long productId, Long environmentId, String query, Map<String, String> given, Long pickedSystem,
                        String pickedIdentifier) {
        Set<String> blanks = QueryBlanks.inQuery(query);
        Map<String, String> values = new HashMap<>();
        Long systemId = null;
        String systemName = null;
        String identifier = null;
        String problem = null;
        List<DynatraceLogs.SystemService> systems = null;
        for (String blank : blanks.stream().sorted().toList()) {
            String value = given == null ? null : blankToNull(given.get(blank));
            if (blank.startsWith("system")) {
                if (systems == null) {
                    systems = logs.systems(productId, environmentId);
                }
                Optional<DynatraceLogs.SystemService> system = find(systems, value,
                        "system".equals(blank) ? pickedSystem : null);
                if (system.isEmpty()) {
                    problem = first(problem, value == null ? missing(blank)
                            : "There is no system named '" + value + "' in this product.");
                    continue;
                }
                if (systemId == null) {
                    systemId = system.get().id();
                    systemName = system.get().name();
                }
                if (system.get().serviceName() == null) {
                    problem = first(problem, system.get().name() + " has no service name in this environment. Set "
                            + "service.name for it in Attributes & Tools.");
                } else {
                    values.put(blank, system.get().serviceName());
                }
            } else {
                String id = value != null ? value : blankToNull(pickedIdentifier);
                if (id == null) {
                    problem = first(problem, missing(blank));
                } else {
                    identifier = id;
                    values.put(blank, id);
                }
            }
        }
        String filled = QueryBlanks.fill(query, values);
        if (filled.length() > MAX_FILLED_QUERY) {
            problem = first(problem, "The query is too long once its values are filled in.");
        }
        return new Filled(filled, systemId, systemName, identifier, problem);
    }

    private static Optional<DynatraceLogs.SystemService> find(List<DynatraceLogs.SystemService> systems, String name,
                                                             Long id) {
        if (name != null) {
            return systems.stream().filter(s -> s.name().equalsIgnoreCase(name)).findFirst();
        }
        return id == null ? Optional.empty() : systems.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    private static String missing(String blank) {
        return "Choose a value for {" + blank + "} to run this query.";
    }

    private static String first(String current, String next) {
        return current != null ? current : next;
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static String checkedQuery(String tool, String query) {
        if (!PromptService.TOOL.equalsIgnoreCase(tool)) {
            throw new BadRequestException("Only Dynatrace queries are supported");
        }
        PromptService.refuseTokens(query);
        String clean = PromptService.normalize(query);
        if (clean == null || !QueryBlanks.readsOnly(clean)) {
            throw new BadRequestException("A query must start with fetch or timeseries");
        }
        if (QueryBlanks.inRawString(clean)) {
            throw new BadRequestException("A blank cannot be inside a \"\"\" string; use ordinary quotes");
        }
        return clean;
    }

    private Environment environment(Product product, Long requested) {
        Long id = requested != null ? requested : product.getDefaultEnvironmentId();
        if (id != null) {
            return environments.require(product.getId(), id);
        }
        return environments.list(product.getId()).stream().findFirst()
                .orElseThrow(() -> new BadRequestException("The product has no environment"));
    }

    /** The connector that reads the product's Dynatrace logs, when Flowark may read them at all. */
    private Connector connector(Product product, Environment env) {
        if ("links_only".equals(product.getInvestigationModeDefault())) {
            throw new ServiceUnavailableException("The product is in Links-Only mode: Flowark reads no tool");
        }
        if (!properties.configured()) {
            throw new ServiceUnavailableException("The agent service is not set up (FLOWARK_AGENT_URL is empty)");
        }
        if (!ai.isEnabled(product.getOrganizationId(), env.getId())) {
            throw new ServiceUnavailableException("Reading is switched off for this environment (Settings, AI model)");
        }
        List<String> tools = logs.toolNames(product.getId());
        if (tools.isEmpty()) {
            throw new ServiceUnavailableException("This product has no Dynatrace log search");
        }
        List<Connector> saved = connectors.forProduct(product.getId()).stream()
                .filter(c -> tools.contains(c.tool())).toList();
        if (saved.isEmpty()) {
            throw new ServiceUnavailableException("No connection is set up for " + tools.get(0)
                    + " (Settings, Connectors)");
        }
        return saved.stream().filter(c -> c.capabilities().contains(Operation.RUN_PANEL_QUERY)).findFirst()
                .orElseThrow(() -> new ServiceUnavailableException("The connection of " + saved.get(0).tool()
                        + " does not allow run_panel_query; turn it on in Settings, Connectors"));
    }

    private Window lastHour() {
        Instant to = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        return new Window(to.minus(Duration.ofHours(1)), to);
    }
}
