package com.flowark.model.agent;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Locale;

/** Enums of the agent contracts (docs/schema/agents). Wire values are lowercase, as in the JSON Schemas. */
public final class AgentEnums {

    /** Contract version carried by every top-level message. */
    public static final String VERSION = "flowark/v1";

    private AgentEnums() {
    }

    /** What a plan step reads. */
    @Schema(description = "What a plan step reads: logs, trace or health.")
    public enum Signal {
        LOGS, TRACE, HEALTH;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Result for one system. */
    @Schema(description = "Result for one system: ok, failed, affected (healthy itself but hurt by another system), "
            + "unknown (checked, cannot tell), not_reached (an external system the caller never reached) or "
            + "not_checked (budget reached, skipped or no readable tool) or not_applicable (a database, broker or other system "
            + "judged from its dashboards, with none attached: not a problem) or info (the result of a saved query: "
            + "neither OK nor failed).")
    public enum Status {
        OK, FAILED, AFFECTED, UNKNOWN, NOT_REACHED, NOT_CHECKED, NOT_APPLICABLE, INFO;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** One kind of check of a combined question. */
    @Schema(description = "A kind of check: response_time, errors, problems or dashboard.")
    public enum CheckKind {
        RESPONSE_TIME, ERRORS, PROBLEMS, DASHBOARD;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** How sure a claim is. */
    @Schema(description = "How sure a claim is: confirmed (read from a tool), inferred (concluded from related "
            + "evidence) or unknown.")
    public enum Confidence {
        CONFIRMED, INFERRED, UNKNOWN;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** How a tool is reached. */
    @Schema(description = "How the agent service reaches a tool: the official CLI or an MCP server.")
    public enum Transport {
        CLI, MCP;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** A read operation of a vendor adapter. */
    @Schema(description = "A read operation a vendor adapter can offer.")
    public enum Operation {
        SEARCH_LOGS, GET_TRACE, LIST_PROBLEMS, SERVICE_HEALTH, GET_DASHBOARD, RUN_PANEL_QUERY;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Normalised error code for tool reads. */
    @Schema(description = "Normalised error code for tool reads and agent failures.")
    public enum ErrorCode {
        UNAUTHORIZED, RATE_LIMITED, TIMEOUT, UNAVAILABLE, NOT_ALLOWED, INVALID_RESULT, NOT_SUPPORTED, CIRCUIT_OPEN,
        BUDGET_REACHED, INVALID_MODEL_OUTPUT, OTHER;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Type of a stream event. */
    @Schema(description = "Type of a stream event sent to the UI.")
    public enum EventType {
        PLAN, PROGRESS, SYSTEM_RESULT, CLARIFY, ANSWER, USAGE, FALLBACK, ERROR, TRACE;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Which field an identifier is searched in. */
    @Schema(description = "What kind of identifier a question names: a correlation id (follows one request through the "
            + "systems), an object id (the primary key of an order, payment, customer...) or any (not known: searched "
            + "in the correlation field or as free text in the log message, in one query).")
    public enum IdentifierRole {
        CORRELATION_ID, OBJECT_ID, ANY;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** The overall result of an answer. */
    @Schema(description = "The overall result of an answer, computed in code from the rows: failed, success, unclear or info "
            + "(a saved query).")
    public enum Verdict {
        SUCCESS, FAILED, UNCLEAR, INFO;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Why the links fallback is shown. */
    @Schema(description = "Why Investigate fell back to the links result.")
    public enum FallbackReason {
        AGENT_UNAVAILABLE, AGENT_FAILED, AI_DISABLED, NOT_CONFIGURED, SPEND_CAP_REACHED, MODE_LINKS_ONLY;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
