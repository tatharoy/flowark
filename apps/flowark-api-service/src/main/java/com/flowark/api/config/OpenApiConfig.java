package com.flowark.api.config;

import com.flowark.api.config.doc.Errors;
import com.flowark.model.common.ErrorResponse;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;

/** OpenAPI metadata: overview and quick start, tag descriptions, shared error responses, parameter descriptions. */
@Configuration
public class OpenApiConfig {

    static {
        // The ask endpoint streams server-sent events; the spec shows its body as plain text, not SseEmitter fields.
        org.springdoc.core.utils.SpringDocUtils.getConfig().replaceWithClass(
                org.springframework.web.servlet.mvc.method.annotation.SseEmitter.class, String.class);
    }


    private static final String OVERVIEW = """
            Flowark helps support teams find where a transaction went across a distributed system, and where it \
            stopped. It is **read-only**: it never calls or changes the systems it investigates. Instead it builds \
            **deep links** into the tools you already use (Splunk, Datadog, Kibana, Dynatrace, Grafana, CloudWatch or \
            your own) with the identifier, time range and index pre-filled.

            ## Quick start
            1. **Create a product** (`POST /api/v1/products`). Everything else lives under \
            `/api/v1/products/{productId}/...`.
            2. **Add environments** (dev, staging, production) and **tools** with a base URL per environment.
            3. **Describe where things run**: **platforms** (a cloud cluster, SaaS, on-premise) and the **systems** \
            (applications, databases, brokers...) on them. Add **attributes** (fields per tool type, environment \
            and region) so links are filtered, and static **dashboards** where you have them.
            4. **Define workflows**: an entry point plus the systems and connections a request passes through. \
            Import many at once with the AI prompt template (`GET .../workflows/ai-prompt-template`).
            5. **Preview** how a system would be searched (`GET .../investigations/context`).
            6. **Investigate** (`POST .../investigations`). The result mode depends on what you send:
               * identifier + workflow and/or system: **A** (one deep link per system)
               * identifier only: **B** (one aggregated search link)
               * workflow and/or system only: **C** (a health table)

            Each tool link comes with a **loginUrl**: open it first to sign in, then open the deep link.

            The server starts with demo data (products *Flowark Demo* and *Logistics Platform*) unless \
            `flowark.seed.enabled=false`, so every endpoint here can be tried straight away.

            ## Conventions
            * JSON field names are camelCase; enum values are lowercase (`ai_assisted`), HTTP methods uppercase.
            * Collections that can grow (systems, workflows) are paged with the optional \
            `page`, `size` (max 200) and `sort` query parameters. Others return a plain list.
            * Every error has the same shape, see the `ErrorResponse` schema. No stack traces are ever returned.
            * Environments and tools belong to an organization and are shared by its products; other names are \
            unique within their product. Names are compared case-insensitively. HTML tags in text are removed.
            * The API has no authentication in this release; run it on a trusted network.
            """;

    @Bean
    public OpenAPI flowarkOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Flowark API")
                        .version("v1")
                        .description(OVERVIEW)
                        .contact(new Contact().name("Flowark").url("https://github.com/tatharoy/flowark"))
                        .license(new License().name("AGPL-3.0")
                                .url("https://www.gnu.org/licenses/agpl-3.0.html")))
                .tags(List.of(
                        tag("Investigations", "The core feature: turn an identifier, workflow or system into deep "
                                + "links or a health table."),
                        tag("Organizations", "The company or unit that runs Flowark. It owns the environments and "
                                + "tools; each of its products chooses the ones it uses."),
                        tag("Products", "A product belongs to one organization and holds its platforms, systems, "
                                + "workflows and settings, plus the organization environments and tools it uses."),
                        tag("Environments", "Deployment stages such as dev, staging and production, defined once per "
                                + "organization. The product paths list and change the ones a product uses."),
                        tag("Tools", "Monitoring and logging tools that investigation links open, defined once per "
                                + "organization with a base URL per environment. The product paths list and change "
                                + "the ones a product uses."),
                        tag("Platforms", "Where systems run: cloud clusters, SaaS services and on-premise "
                                + "installations, with their locations, environments, attributes and dashboards."),
                        tag("Systems", "The inventory of applications, databases, brokers and other components, each "
                                + "on one platform. Supports search, filtering and bulk import."),
                        tag("Workflows", "One API path through the systems: entry point, systems and enriched "
                                + "connections. Supports JSON import and a topology view."),
                        tag("Setup Wizard", "Five-step first-run onboarding whose progress is saved on the server."),
                        tag("Settings", "Configuration in three tiers: essential, analysis and advanced."),
                        tag("Configuration", "Export, check and apply everything configured for a product as one "
                                + "JSON document (environments, tools, platforms, systems, workflows)."),
                        tag("Attributes", "The fields tools search with: which values reach a system, which one wins, "
                                + "the final query per tool, learning fields from a pasted sample and changing "
                                + "fields on any object."),
                        tag("Catalog", "What Flowark knows by itself, for example the vendors it builds links for."),
                        tag("Schemas", "Machine-readable schemas, for example the JSON Schema of the product "
                                + "definition document."),
                        tag("Onboarding", "The AI prompt (a GitHub Copilot prompt file, a Claude skill, a Cursor rule) "
                                + "that discovers a product's platforms, systems, workflows and log fields from its "
                                + "repositories and writes one JSON file to load."),
                        tag("Ask", "Natural-language Investigate: ask a question in plain words and read the "
                                + "answer as it streams in. Falls back to the links when AI is off or fails."),
                        tag("Prompts", "The Prompt library of a product: the questions people save and ask again, and the "
                                + "Dynatrace queries behind some of them."),
                        tag("Agent tools", "Internal callbacks of the agent service: the Flowark tools, called "
                                + "with a short-lived signed run token. Not for users."),
                        tag("Export", "Everything in Flowark's database as a SQL script for PostgreSQL, MySQL (and variants) "
                                + "or Oracle, to move a database that was only for trying Flowark (in-memory H2, SQLite) "
                                + "into a production database once. Read-only: Flowark never connects to the target.")));
    }

    private static Tag tag(String name, String description) {
        return new Tag().name(name).description(description);
    }

    /** Registers the shared error body and adds descriptions to common path and query parameters. */
    @Bean
    public OpenApiCustomizer documentationCustomizer() {
        return openApi -> {
            Components components = openApi.getComponents() == null ? new Components() : openApi.getComponents();
            openApi.components(components);
            ModelConverters.getInstance().readAll(ErrorResponse.class).forEach(components::addSchemas);
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((path, item) -> item.readOperations().forEach(op -> {
                if (op.getParameters() != null) {
                    op.getParameters().forEach(p -> describe(path, p));
                }
            }));
        };
    }

    /** Adds the documented error responses (declared with {@link Errors}) to each operation. */
    @Bean
    public OperationCustomizer errorResponseCustomizer() {
        return (operation, handlerMethod) -> {
            Errors errors = handlerMethod.getMethodAnnotation(Errors.class);
            if (errors != null) {
                Arrays.stream(errors.value()).forEach(code -> addError(operation, code));
            }
            addError(operation, 500);
            return operation;
        };
    }

    private static void addError(Operation operation, int code) {
        String key = String.valueOf(code);
        if (operation.getResponses() != null && operation.getResponses().containsKey(key)) {
            return;
        }
        Schema<?> ref = new Schema<>().$ref("#/components/schemas/ErrorResponse");
        MediaType media = new MediaType().schema(ref).addExamples("error", new Example()
                .summary("Error body").value(errorExample(code)));
        operation.getResponses().addApiResponse(key, new ApiResponse().description(errorDescription(code))
                .content(new Content().addMediaType("application/json", media)));
    }

    private static String errorExample(int code) {
        String message = switch (code) {
            case 400 -> "Validation failed";
            case 401 -> "The run token is missing, invalid or expired";
            case 404 -> "Product 99 was not found";
            case 409 -> "A system named 'Payment API' already exists";
            case 413 -> "The uploaded file is too large";
            case 503 -> "The agent service could not be reached";
            default -> "An unexpected error occurred";
        };
        String details = code == 400 ? "[ { \"field\": \"name\", \"message\": \"must not be blank\" } ]" : "[]";
        return "{ \"timestamp\": \"2026-11-05T10:15:30Z\", \"status\": " + code + ", \"error\": \""
                + HttpStatus.valueOf(code).getReasonPhrase() + "\", \"message\": \"" + message
                + "\", \"details\": " + details + " }";
    }

    private static String errorDescription(int code) {
        return switch (code) {
            case 400 -> "The request is invalid: a field failed validation, the body or a parameter is malformed, "
                    + "or a referenced item does not belong to this product. `details` lists the problems.";
            case 401 -> "The bearer run token is missing, has a bad signature, has expired, or belongs to another run.";
            case 404 -> "An item in the path (or a referenced workflow/system) does not exist, or belongs to "
                    + "another product.";
            case 409 -> "The request conflicts with existing data, for example a duplicate name or an item that "
                    + "is still in use. `details` names the items involved.";
            case 413 -> "The uploaded file is larger than 5 MB.";
            case 503 -> "Flowark cannot read the tool now: the agent service or a connection is missing, or reading is "
                    + "switched off.";
            default -> "Unexpected server error. The body is generic and never contains internals.";
        };
    }

    private static final Set<String> PAGING = Set.of("page", "size", "sort");

    private static final Map<String, String[]> PARAMETERS = Map.ofEntries(
            Map.entry("key", new String[] {"Key of the prompt, as listed by `GET /prompts`.", "full-health-check"}),
            Map.entry("productId", new String[] {"Product the request applies to.", "1"}),
            Map.entry("runId", new String[] {"Id of the question's run, returned in the X-Flowark-Request "
                    + "header of the ask call.", "run-7f3a"}),
            Map.entry("organizationId", new String[] {"Organization the request applies to.", "1"}),
            Map.entry("page", new String[] {"Zero-based page index. Optional, default 0.", "0"}),
            Map.entry("size", new String[] {"Page size. Optional, default 20, maximum 200.", "20"}),
            Map.entry("sort", new String[] {"Optional sort as `property,direction`, for example `name,desc`. "
                    + "Only the properties named in the endpoint description are accepted.", "name,asc"}),
            Map.entry("q", new String[] {"Optional case-insensitive text matched against the name (partial "
                    + "matches allowed).", "pay"}),
            Map.entry("type", new String[] {"Optional system type filter, for example `database`.", "database"}),
            Map.entry("platformId", new String[] {"Optional platform filter.", "1"}),
            Map.entry("name", new String[] {"Name of the onboarding prompt, as listed by `GET /onboarding/prompts`: "
                    + "`product-discovery`.", "product-discovery"}),
            Map.entry("team", new String[] {"Optional team filter: the exact owning team (the system's `owner` "
                    + "metadata), case-insensitive.", "Payments"}),
            Map.entry("region", new String[] {"Optional region (a platform location) for multi-region "
                    + "environments; the platform's default location is used when left out.", "eastus"}),
            Map.entry("environmentId", new String[] {"Optional environment filter.", "3"}),
            Map.entry("toolId", new String[] {"Optional tool entry to look at; all tool entries that apply are used "
                    + "when left out.", "1"}),
            Map.entry("identifierRole", new String[] {"Which kind of identifier the value is: `correlation_id` "
                    + "(default) or `object_id`.", "correlation_id"}),
            Map.entry("identifier", new String[] {"Optional identifier value, to show the query as it would be "
                    + "searched.", "corr-abc-123"}),
            Map.entry("workflowId", new String[] {"Optional workflow filter.", "1"}),
            Map.entry("systemId", new String[] {"Optional system filter.", "3"}),
            Map.entry("tag", new String[] {"Optional tag filter (case-insensitive exact match).", "critical"}),
            Map.entry("favorite", new String[] {"Optional favorites filter.", "true"}),
            Map.entry("entryType", new String[] {"Optional entry type filter: http, grpc, soap, graphql, websocket, "
                    + "message, schedule, event, file, database_trigger or manual.", "schedule"}),
            Map.entry("entryMethod", new String[] {"Optional entry point HTTP method filter.", "POST"}),
            Map.entry("search", new String[] {"Optional case-insensitive text matched against the workflow name.",
                    "payment"}),
            Map.entry("file", new String[] {"The file to import: .csv, .xlsx, .json, .yaml or .yml, at most 5 MB "
                    + "and 5,000 rows. The first row of a table is the header.", null}),
            Map.entry("mode", new String[] {"How to apply: `merge` (default) creates and updates; `sync` also "
                    + "deletes what the document leaves out and needs `prune=true`.", "merge"}),
            Map.entry("dryRun", new String[] {"When true nothing is written and the plan is returned.", "true"}),
            Map.entry("prune", new String[] {"Confirms that `mode=sync` may delete items the document leaves out.",
                    "false"}),
            Map.entry("duplicatePolicy", new String[] {"What to do with rows that already exist: `skip` (default) "
                    + "or `update`.", "skip"}));

    private static void describe(String path, Parameter parameter) {
        String name = parameter.getName();
        if ("id".equals(name)) {
            parameter.setDescription("Identifier of the " + resource(path) + ".");
            parameter.setExample(1);
            return;
        }
        String[] documented = PARAMETERS.get(name);
        if (documented == null) {
            return;
        }
        boolean generic = parameter.getDescription() == null || parameter.getDescription().isBlank();
        if (generic || PAGING.contains(name)) {
            parameter.setDescription(documented[0]);
        }
        if (parameter.getExample() == null && documented[1] != null) {
            parameter.setExample(typedExample(parameter, documented[1]));
        }
    }

    /** Swagger UI cannot send an array parameter whose example is plain text, so match the schema type. */
    private static Object typedExample(Parameter parameter, String example) {
        return switch (schemaType(parameter)) {
            case "array" -> List.of(example);
            case "integer" -> Long.valueOf(example);
            case "boolean" -> Boolean.valueOf(example);
            default -> example;
        };
    }

    private static String schemaType(Parameter parameter) {
        Schema<?> schema = parameter.getSchema();
        if (schema == null) {
            return "string";
        }
        if (schema.getType() != null) {
            return schema.getType();
        }
        Set<String> types = schema.getTypes();
        return types == null || types.isEmpty() ? "string" : types.iterator().next();
    }

    /** Names the resource of an {@code {id}} path variable from the segment before it. */
    private static String resource(String path) {
        String[] segments = path.split("/");
        for (int i = segments.length - 1; i > 0; i--) {
            if ("{id}".equals(segments[i])) {
                String plural = segments[i - 1];
                String singular = plural.endsWith("ies") ? plural.substring(0, plural.length() - 3) + "y"
                        : plural.endsWith("s") ? plural.substring(0, plural.length() - 1) : plural;
                return singular.replace('-', ' ').toLowerCase(Locale.ROOT);
            }
        }
        return "item";
    }
}
