package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.model.dashboardlink.DashboardLinkRequest;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.SystemType;
import com.flowark.model.investigation.InvestigationRequest;
import com.flowark.model.product.ProductRequest;
import com.flowark.model.system.SystemRequest;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.WorkflowRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private Set<String> properties(Object value) {
        return validator.validate(value).stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(Collectors.toSet());
    }

    @Test
    void shouldRejectBlankProductName() {
        assertThat(properties(new ProductRequest(" ", null, null, null))).containsExactly("name");
    }

    @Test
    void shouldRejectSystemWithoutNameTypeOrEnvironments() {
        SystemRequest request = new SystemRequest("", null, null, null, null, null, null, null, null, null, null,
                null, null, null, Set.of());
        assertThat(properties(request)).containsExactlyInAnyOrder("name", "type", "environmentIds");
    }

    @Test
    void shouldAcceptValidSystem() {
        SystemRequest request = new SystemRequest("Pay", null, SystemType.MICROSERVICE, null, null, null, null,
                null, null, "https://git.example.com/pay", null, null, null, null, Set.of(1L));
        assertThat(request.environmentIds()).hasSize(1);
        assertThat(properties(request)).isEmpty();
    }

    @Test
    void shouldRejectInvestigationWithoutIdentifierWorkflowOrSystem() {
        assertThat(validator.validate(new InvestigationRequest(" ", null, null, 1L, null, null))).hasSize(1);
    }

    @Test
    void shouldAcceptInvestigationWithOnlyAWorkflow() {
        assertThat(validator.validate(new InvestigationRequest(null, 5L, null, 1L, null, null))).isEmpty();
    }

    @Test
    void shouldRequireEnvironmentOnInvestigation() {
        assertThat(properties(new InvestigationRequest("abc", null, null, null, null, null)))
                .containsExactly("environmentId");
    }

    @Test
    void shouldRejectNonHttpDashboardUrls() {
        for (String bad : List.of("javascript:alert(1)", "ftp://host/x", "not a url", "http://", "//host/x")) {
            DashboardLinkRequest request = new DashboardLinkRequest(1L, 1L, null, null, "d", bad, null, null);
            assertThat(properties(request)).as(bad).containsExactly("url");
        }
    }

    @Test
    void shouldAcceptHttpUrlsIncludingTemplatePlaceholders() {
        for (String ok : List.of("https://grafana.example.com/d/abc?x=1", "http://localhost:3000/board",
                "https://splunk.example.com/search?q={{correlation_id}}")) {
            DashboardLinkRequest request = new DashboardLinkRequest(1L, 1L, null, null, "d", ok, null, null);
            assertThat(properties(request)).as(ok).isEmpty();
        }
    }

    @Test
    void shouldRejectWorkflowWithoutEntryPointOrSystems() {
        WorkflowRequest request = new WorkflowRequest("w", null, null, false, null, List.of(), null, null);
        assertThat(properties(request)).containsExactlyInAnyOrder("entryPoint", "systemIds");
    }

    @Test
    void shouldAcceptMinimalWorkflow() {
        WorkflowRequest request = new WorkflowRequest("w", null, new EntryPoint(1L, HttpMethod.GET, "/x"), false,
                null, List.of(1L), null, null);
        assertThat(properties(request)).isEmpty();
    }
}
