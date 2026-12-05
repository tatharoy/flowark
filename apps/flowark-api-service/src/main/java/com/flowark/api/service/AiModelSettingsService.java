package com.flowark.api.service;

import com.flowark.api.catalog.EnvironmentCatalog;
import com.flowark.api.domain.model.AiEnvironmentSwitch;
import com.flowark.api.domain.model.AiSettings;
import com.flowark.api.domain.model.AiSpendMonth;
import com.flowark.api.domain.model.Environment;
import com.flowark.api.domain.repository.AiEnvironmentSwitchRepository;
import com.flowark.api.domain.repository.AiSettingsRepository;
import com.flowark.api.domain.repository.AiSpendMonthRepository;
import com.flowark.api.web.exception.BadRequestException;
import com.flowark.model.settings.AiModelSettings;
import com.flowark.model.settings.AiModelSettings.EnvironmentSwitch;
import com.flowark.model.settings.AiModelSettings.InvestigationLimits;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settings → AI model of an organization: the kill switch per environment, the limits per investigation and the monthly
 * spend cap with one running total per month. Models, turns, tokens, retries and prices are agent-service configuration.
 * Nothing about an individual investigation is stored here.
 */
@Service
@Transactional
public class AiModelSettingsService {

    static final int DEFAULT_TIME_SECONDS = 60;
    static final int DEFAULT_READS = 40;

    private final OrganizationService organizations;
    private final EnvironmentCatalog environments;
    private final AiSettingsRepository settings;
    private final AiEnvironmentSwitchRepository switches;
    private final AiSpendMonthRepository spend;
    private final Clock clock;

    public AiModelSettingsService(OrganizationService organizations, EnvironmentCatalog environments,
                                  AiSettingsRepository settings, AiEnvironmentSwitchRepository switches,
                                  AiSpendMonthRepository spend, Clock clock) {
        this.organizations = organizations;
        this.environments = environments;
        this.settings = settings;
        this.switches = switches;
        this.spend = spend;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AiModelSettings get(Long organizationId) {
        organizations.require(organizationId);
        AiSettings s = settings.findByOrganizationId(organizationId).orElse(null);
        Map<Long, Boolean> on = switches.findByOrganizationId(organizationId).stream()
                .collect(Collectors.toMap(AiEnvironmentSwitch::getEnvironmentId, AiEnvironmentSwitch::isEnabled));
        List<EnvironmentSwitch> list = environments.listInOrganization(organizationId).stream()
                .map(e -> new EnvironmentSwitch(e.getId(), e.getName(), on.getOrDefault(e.getId(), false))).toList();
        String month = month();
        BigDecimal total = spend.findByOrganizationIdAndMonth(organizationId, month).map(AiSpendMonth::getTotal)
                .orElse(BigDecimal.ZERO);
        return new AiModelSettings(list, new InvestigationLimits(s == null ? DEFAULT_TIME_SECONDS : s.getTimeSeconds(),
                s == null ? DEFAULT_READS : s.getMaxReads()), s == null ? null : s.getMonthlyCap(), total, month);
    }

    public AiModelSettings update(Long organizationId, AiModelSettings request) {
        organizations.require(organizationId);
        AiSettings s = settings.findByOrganizationId(organizationId).orElseGet(() -> {
            AiSettings created = new AiSettings();
            created.setOrganizationId(organizationId);
            return created;
        });
        s.setTimeSeconds(request.limits().timeSeconds());
        s.setMaxReads(request.limits().reads());
        s.setMonthlyCap(request.monthlySpendCap());
        settings.save(s);
        if (request.environments() != null) {
            for (EnvironmentSwitch requested : request.environments()) {
                Environment env = environments.findInOrganization(organizationId, requested.environmentId())
                        .orElseThrow(() -> new BadRequestException("Environment " + requested.environmentId()
                                + " does not belong to this organization"));
                AiEnvironmentSwitch row = switches.findByOrganizationIdAndEnvironmentId(organizationId, env.getId())
                        .orElseGet(() -> {
                            AiEnvironmentSwitch created = new AiEnvironmentSwitch();
                            created.setOrganizationId(organizationId);
                            created.setEnvironmentId(env.getId());
                            return created;
                        });
                row.setEnabled(requested.enabled());
                switches.save(row);
            }
        }
        return get(organizationId);
    }

    /** AI is opt-in: off until an admin switches the environment on. */
    @Transactional(readOnly = true)
    public boolean isEnabled(Long organizationId, Long environmentId) {
        return switches.findByOrganizationIdAndEnvironmentId(organizationId, environmentId)
                .map(AiEnvironmentSwitch::isEnabled).orElse(false);
    }

    @Transactional(readOnly = true)
    public InvestigationLimits limits(Long organizationId) {
        return get(organizationId).limits();
    }

    /** True when this month's running total has reached the cap; false when there is no cap. */
    @Transactional(readOnly = true)
    public boolean capReached(Long organizationId) {
        AiModelSettings current = get(organizationId);
        return current.monthlySpendCap() != null && current.spentThisMonth().compareTo(current.monthlySpendCap()) >= 0;
    }

    /** Adds one run's cost to the month's running total. Only the total is kept, never the run. */
    public void addSpend(Long organizationId, BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            return;
        }
        String month = month();
        AiSpendMonth row = spend.findByOrganizationIdAndMonth(organizationId, month).orElseGet(() -> {
            AiSpendMonth created = new AiSpendMonth();
            created.setOrganizationId(organizationId);
            created.setMonth(month);
            return created;
        });
        row.setTotal(row.getTotal().add(amount));
        spend.save(row);
    }

    private String month() {
        return YearMonth.now(clock.withZone(ZoneOffset.UTC)).toString();
    }
}
