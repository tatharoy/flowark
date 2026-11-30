package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.model.context.Dashboard;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.HttpMethod;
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
        assertThat(properties(new ProductRequest(" ", null, null, null, null, null, null, null))).containsExactly("name");
    }

    @Test
    void shouldRejectBlankOrganizationName() {
        assertThat(properties(new com.flowark.model.organization.OrganizationRequest(" ", null, null)))
                .containsExactly("name");
    }

    @Test
    void shouldAcceptOrganizationWithOnlyAName() {
        assertThat(properties(new com.flowark.model.organization.OrganizationRequest("Acme", null, null))).isEmpty();
    }

    @Test
    void shouldRejectTooManyOverrideEntries() {
        java.util.List<com.flowark.model.context.AttributeEntry> many = java.util.Collections.nCopies(51,
                new com.flowark.model.context.AttributeEntry(null, null, null, java.util.List.of()));
        assertThat(properties(new com.flowark.model.organization.ScopeItemRequest(many))).containsExactly("attributes");
    }

    @Test
    void shouldRejectSystemWithoutNameTypeOrPlatform() {
        SystemRequest request = new SystemRequest("", null, null, "", null, null, null);
        assertThat(properties(request)).containsExactlyInAnyOrder("name", "type", "platformId");
    }

    @Test
    void shouldAcceptValidSystem() {
        SystemRequest request = new SystemRequest("Pay", null, 1L, "application", null, null, null);
        assertThat(properties(request)).isEmpty();
    }

    @Test
    void shouldRejectUppercaseSystemType() {
        SystemRequest request = new SystemRequest("Pay", null, 1L, "Application", null, null, null);
        assertThat(properties(request)).containsExactly("type");
    }

    @Test
    void shouldRejectInvestigationWithoutIdentifierWorkflowOrSystem() {
        assertThat(validator.validate(new InvestigationRequest(" ", null, null, 1L, null, null, null, null))).hasSize(1);
    }

    @Test
    void shouldAcceptInvestigationWithOnlyAWorkflow() {
        assertThat(validator.validate(new InvestigationRequest(null, 5L, null, 1L, null, null, null, null))).isEmpty();
    }

    @Test
    void shouldRequireEnvironmentOnInvestigation() {
        assertThat(properties(new InvestigationRequest("abc", null, null, null, null, null, null, null)))
                .containsExactly("environmentId");
    }

    @Test
    void shouldRejectNonHttpDashboardUrls() {
        for (String bad : List.of("javascript:alert(1)", "ftp://host/x", "not a url", "http://", "//host/x")) {
            Dashboard request = new Dashboard("d", bad, null, null, null, null, null, null, null);
            assertThat(properties(request)).as(bad).containsExactly("url");
        }
    }

    @Test
    void shouldAcceptHttpUrlsIncludingTemplatePlaceholders() {
        for (String ok : List.of("https://grafana.example.com/d/abc?x=1", "http://localhost:3000/board",
                "https://splunk.example.com/search?q={{correlation_id}}")) {
            Dashboard request = new Dashboard("d", ok, null, null, null, null, null, null, null);
            assertThat(properties(request)).as(ok).isEmpty();
        }
    }

    @Test
    void shouldRejectWorkflowWithoutEntryPointOrSystems() {
        WorkflowRequest request = new WorkflowRequest("w", null, null, false, null, List.of(), null, null, null, null, null);
        assertThat(properties(request)).containsExactlyInAnyOrder("entryPoint", "systemIds");
    }

    @Test
    void shouldRequireAMethodOnlyForHttpEntryPoints() {
        assertThat(validator.validate(new EntryPoint(1L, null, "/x", EntryType.HTTP))).hasSize(1);
        assertThat(validator.validate(new EntryPoint(1L, null, "/x", null))).hasSize(1);
        assertThat(validator.validate(new EntryPoint(1L, HttpMethod.POST, "orders.v1", EntryType.MESSAGE)))
                .hasSize(1);
        assertThat(validator.validate(new EntryPoint(1L, null, "0 2 * * *", EntryType.SCHEDULE))).isEmpty();
        assertThat(validator.validate(new EntryPoint(1L, HttpMethod.GET, "/x", null))).isEmpty();
    }

    @Test
    void shouldAcceptMinimalWorkflow() {
        WorkflowRequest request = new WorkflowRequest("w", null, new EntryPoint(1L, HttpMethod.GET, "/x"), false,
                null, List.of(1L), null, null, null, null, null);
        assertThat(properties(request)).isEmpty();
    }
}
