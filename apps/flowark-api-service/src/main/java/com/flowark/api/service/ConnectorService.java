package com.flowark.api.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.flowark.api.agent.AgentClient;
import com.flowark.api.agent.AgentUnavailableException;
import com.flowark.api.catalog.ToolCatalog;
import com.flowark.api.config.AgentProperties;
import com.flowark.api.domain.model.AiConnector;
import com.flowark.api.domain.model.Tool;
import com.flowark.api.domain.repository.AiConnectorRepository;
import com.flowark.api.support.JsonSupport;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.api.web.exception.ResourceNotFoundException;
import com.flowark.model.agent.AgentCommon.Connector;
import com.flowark.model.agent.AgentEnums;
import com.flowark.model.agent.AgentEnums.Operation;
import com.flowark.model.agent.AgentEnums.Transport;
import com.flowark.model.agent.AgentMessages.ConnectorTestRequest;
import com.flowark.model.common.FieldErrorDetail;
import com.flowark.model.settings.ConnectorDto;
import com.flowark.model.settings.ConnectorRequest;
import com.flowark.model.settings.ConnectorTestResult;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settings → Connectors: how Flowark reads each tool of an organization (the vendor CLI or an MCP server, the read operations
 * allowed, limits) and the reference to its read-only credential. Only a reference into the secret store is ever stored: a token
 * or key is refused. Nothing here is logged except ids.
 */
@Service
@Transactional
public class ConnectorService {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() { };
    private static final Pattern REFERENCE = Pattern.compile("^(env|file|vault|aws-sm|azure-kv|gcp-sm|cyberark):\\S+$");
    private static final List<String> TOKEN_PREFIXES = List.of("dt0s16.", "dt0c01.", "sk-", "xox", "ghp_", "AKIA");
    /** Prefixes that cannot start a variable or path name, so they are also checked after the scheme. */
    private static final List<String> HARD_PREFIXES = List.of("dt0s16.", "dt0c01.", "sk-", "ghp_");
    private static final int MAX_REFERENCE = 300;
    static final String REFUSED = "Store a reference into the secret store (for example env:NAME), never the secret itself";

    private final OrganizationService organizations;
    private final ToolCatalog tools;
    private final AiConnectorRepository connectors;
    private final JsonSupport json;
    private final AgentProperties properties;
    private final AgentClient agent;

    public ConnectorService(OrganizationService organizations, ToolCatalog tools, AiConnectorRepository connectors,
                            JsonSupport json, AgentProperties properties, AgentClient agent) {
        this.organizations = organizations;
        this.tools = tools;
        this.connectors = connectors;
        this.json = json;
        this.properties = properties;
        this.agent = agent;
    }

    /** One row per tool of the organization; a tool without a connector has configured false. */
    @Transactional(readOnly = true)
    public List<ConnectorDto> list(Long organizationId) {
        organizations.require(organizationId);
        Map<Long, AiConnector> byTool = connectors.findByOrganizationId(organizationId).stream()
                .collect(Collectors.toMap(AiConnector::getToolId, Function.identity()));
        return tools.listInOrganization(organizationId).stream().map(t -> dto(t, byTool.get(t.getId()))).toList();
    }

    public ConnectorDto save(Long organizationId, Long toolId, ConnectorRequest request) {
        Tool tool = requireTool(organizationId, toolId);
        validate(request);
        AiConnector row = connectors.findByOrganizationIdAndToolId(organizationId, toolId).orElseGet(() -> {
            AiConnector created = new AiConnector();
            created.setOrganizationId(organizationId);
            created.setToolId(toolId);
            return created;
        });
        row.setTransport(request.transport().value());
        row.setCapabilities(json.write(new LinkedHashSet<>(request.capabilities()).stream().map(Operation::value).toList()));
        row.setMaxConcurrent(request.maxConcurrent());
        row.setRateLimitPerMinute(request.rateLimitPerMinute());
        row.setCliVersion(blankToNull(request.cliVersion()));
        row.setMcpUrl(request.transport() == Transport.MCP ? blankToNull(request.mcpUrl()) : null);
        row.setSecretRef(request.secretRef().trim());
        return dto(tool, connectors.save(row));
    }

    public void delete(Long organizationId, Long toolId) {
        requireTool(organizationId, toolId);
        connectors.findByOrganizationIdAndToolId(organizationId, toolId).ifPresent(connectors::delete);
    }

    /**
     * The "Test read": asks the agent service to run one small read through the saved connector. The answer is shown once and
     * never stored; a failure, or an agent service that is not set up, is an answer (ok false), not an error.
     */
    @Transactional(readOnly = true)
    public ConnectorTestResult test(Long organizationId, Long toolId) {
        Tool tool = requireTool(organizationId, toolId);
        AiConnector row = connectors.findByOrganizationIdAndToolId(organizationId, toolId).orElse(null);
        if (row == null) {
            return new ConnectorTestResult(false, "No connector is saved for " + tool.getName() + ": save one first", 0);
        }
        if (!properties.configured()) {
            return new ConnectorTestResult(false, "The agent service is not set up (FLOWARK_AGENT_URL is empty), so the read "
                    + "cannot be tried", 0);
        }
        long started = System.nanoTime();
        try {
            ConnectorTestRequest request = new ConnectorTestRequest(AgentEnums.VERSION, "test-" + UUID.randomUUID(),
                    toAgent(tool, row), null);
            com.flowark.model.agent.AgentMessages.ConnectorTestResult result = agent.testConnector(request);
            return new ConnectorTestResult(result.ok(), result.message(), result.durationMs());
        } catch (AgentUnavailableException e) {
            return new ConnectorTestResult(false, "The agent service could not run the test: " + e.getMessage(),
                    (System.nanoTime() - started) / 1_000_000);
        }
    }

    /** The answer of one log search run through a tool's connector, or why it was not run ({@code ran} false). */
    public record SearchOutcome(boolean ran, boolean ok, Integer rows, Integer matches, String message, long durationMs) {

        static SearchOutcome notRun(String why) {
            return new SearchOutcome(false, false, null, null, why, 0);
        }
    }

    /** True when the organization has saved a connector for the tool. */
    @Transactional(readOnly = true)
    public boolean hasConnector(Long organizationId, Long toolId) {
        return connectors.findByOrganizationIdAndToolId(organizationId, toolId).isPresent();
    }

    /**
     * Runs one log search, as it is, through the saved connector of a tool and says whether it found anything. One read,
     * at most one row, no model call; nothing is stored and no record is returned, only counts. Like the test read, a
     * failure is an answer, not an error.
     */
    @Transactional(readOnly = true)
    public SearchOutcome search(Long organizationId, Long toolId, String query, java.time.Instant from,
                                java.time.Instant to) {
        Tool tool = requireTool(organizationId, toolId);
        AiConnector row = connectors.findByOrganizationIdAndToolId(organizationId, toolId).orElse(null);
        if (row == null) {
            return SearchOutcome.notRun("No connection is set up for " + tool.getName() + " (Settings, Connectors)");
        }
        if (!properties.configured()) {
            return SearchOutcome.notRun("The agent service is not set up (FLOWARK_AGENT_URL is empty)");
        }
        long started = System.nanoTime();
        try {
            ConnectorTestRequest request = new ConnectorTestRequest(AgentEnums.VERSION, "check-" + UUID.randomUUID(),
                    toAgent(tool, row), new com.flowark.model.agent.AgentCommon.Window(from, to), query);
            com.flowark.model.agent.AgentMessages.ConnectorTestResult result = agent.testConnector(request);
            return new SearchOutcome(true, result.ok(), result.rows(), result.matches(), result.message(),
                    result.durationMs());
        } catch (AgentUnavailableException e) {
            return new SearchOutcome(true, false, null, null, "The agent service could not run the search: "
                    + e.getMessage(), (System.nanoTime() - started) / 1_000_000);
        }
    }

    /** The connector as the agent service gets it: the tool's name and vendor, no secret, only the reference. */
    Connector toAgent(Tool tool, AiConnector row) {
        List<String> names = json.read(row.getCapabilities(), STRINGS);
        List<Operation> operations = (names == null ? List.<String>of() : names).stream()
                .map(ConnectorService::operation).toList();
        return new Connector(tool.getName(), Transport.valueOf(row.getTransport().toUpperCase(Locale.ROOT)), operations,
                row.getMaxConcurrent(), row.getRateLimitPerMinute(), row.getCliVersion(), row.getMcpUrl(), row.getSecretRef(),
                tool.getVendor());
    }

    private ConnectorDto dto(Tool tool, AiConnector row) {
        if (row == null) {
            return new ConnectorDto(tool.getId(), tool.getName(), tool.getVendor(), null, List.of(), null, null, null, null,
                    null, false);
        }
        Connector c = toAgent(tool, row);
        return new ConnectorDto(tool.getId(), tool.getName(), tool.getVendor(), c.transport(), c.capabilities(),
                c.maxConcurrent(), c.rateLimitPerMinute(), c.cliVersion(), c.mcpUrl(), c.secretRef(), true);
    }

    private static Operation operation(String value) {
        return Operation.valueOf(value.toUpperCase(Locale.ROOT));
    }

    private Tool requireTool(Long organizationId, Long toolId) {
        organizations.require(organizationId);
        return tools.findInOrganization(organizationId, toolId).orElseThrow(() -> ResourceNotFoundException.of("Tool", toolId));
    }

    private void validate(ConnectorRequest request) {
        String ref = request.secretRef() == null ? "" : request.secretRef().trim();
        if (looksLikeSecret(ref)) {
            throw new BadRequestException(REFUSED, List.of(new FieldErrorDetail("secretRef", REFUSED)));
        }
        if (!REFERENCE.matcher(ref).matches()) {
            String message = "Use a reference such as env:NAME, file:/path, vault:..., aws-sm:..., azure-kv:..., gcp-sm:... or "
                    + "cyberark:...; Flowark never stores a secret";
            throw new BadRequestException("The secret reference is not valid",
                    List.of(new FieldErrorDetail("secretRef", message)));
        }
        if (request.transport() == Transport.MCP && (request.mcpUrl() == null || request.mcpUrl().isBlank())) {
            throw new BadRequestException("The MCP transport needs the address of the MCP server",
                    List.of(new FieldErrorDetail("mcpUrl", "Required for the mcp transport")));
        }
    }

    static boolean looksLikeSecret(String ref) {
        if (ref.length() > MAX_REFERENCE) {
            return true;
        }
        if (TOKEN_PREFIXES.stream().anyMatch(ref::startsWith)) {
            return true;
        }
        int colon = ref.indexOf(':');
        String rest = colon < 0 ? "" : ref.substring(colon + 1);
        return HARD_PREFIXES.stream().anyMatch(rest::startsWith);
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }
}
