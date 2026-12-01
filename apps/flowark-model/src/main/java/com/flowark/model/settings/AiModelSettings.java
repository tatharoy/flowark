package com.flowark.model.settings;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;

/**
 * Settings → AI model of an organization. Only what an admin decides per installation and can change without a
 * restart: AI on or off per environment, the limits per investigation and the monthly spend cap. Models, gateway,
 * turns, tokens, retries, prices and the logging level are agent-service configuration, not settings.
 */
@Schema(description = "Settings → AI model: AI on or off per environment (the kill switch), the limits per "
        + "investigation (time, reads) and the monthly spend cap. Everything else about the agents (models, turns, "
        + "tokens, retries, prices, concurrency, logging level) is agent-service configuration.")
public record AiModelSettings(
        @Schema(description = "One switch per environment of the organization. AI is off for an environment "
                + "that is not switched on.")
        @Valid List<EnvironmentSwitch> environments,
        @Schema(description = "Limits of one investigation.")
        @NotNull @Valid InvestigationLimits limits,
        @Schema(description = "Spend cap per calendar month in the cap currency; Investigate falls back to links only "
                + "when the month's running total reaches it. Absent means no cap.",
                example = "200.00")
        @DecimalMin("0.00") BigDecimal monthlySpendCap,
        @Schema(description = "Running total of this month's spend. Read-only: ignored on update. One number per "
                + "month, never per investigation.", example = "18.40")
        BigDecimal spentThisMonth,
        @Schema(description = "The month the running total belongs to (UTC, yyyy-MM). Read-only.", example = "2026-11")
        String month) {

    /** AI on or off for one environment. */
    @Schema(description = "AI on or off for one environment.")
    public record EnvironmentSwitch(
            @Schema(description = "Environment id.", example = "3") @NotNull Long environmentId,
            @Schema(description = "Environment name. Read-only: ignored on update.", example = "production")
            String environmentName,
            @Schema(description = "True when natural-language Investigate may use AI in this environment.",
                    example = "true") boolean enabled) {
    }

    /** Limits of one investigation. */
    @Schema(description = "Limits of one investigation. At a limit the unchecked systems become Unknown with their "
            + "links.")
    public record InvestigationLimits(
            @Schema(description = "Time per investigation, in seconds.", example = "60")
            @Min(5) @Max(600) int timeSeconds,
            @Schema(description = "Tool reads per investigation.", example = "40")
            @Min(1) @Max(500) int reads) {
    }
}
