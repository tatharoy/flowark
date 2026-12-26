package com.flowark.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.flowark.model.catalog.DialectInfo;
import com.flowark.model.common.ErrorResponse;
import com.flowark.model.enums.DeploymentModel;
import com.flowark.model.enums.EntryType;
import com.flowark.model.enums.ExportContent;
import com.flowark.model.enums.ExportTarget;
import com.flowark.model.enums.HttpMethod;
import com.flowark.model.enums.PlatformType;
import com.flowark.model.enums.Protocol;
import com.flowark.model.export.ExportPreviewDto;
import com.flowark.model.export.ExportStatusDto;
import com.flowark.model.investigation.InvestigationResult;
import com.flowark.model.definition.DefinitionPreview;
import com.flowark.model.definition.DefinitionRequest;
import com.flowark.model.onboarding.OnboardingPromptDto;
import com.flowark.model.organization.OrganizationDto;
import com.flowark.model.organization.ProductScopeDto;
import com.flowark.model.product.ProductDto;
import com.flowark.model.platform.PlatformDto;
import com.flowark.model.platform.PlatformRequest;
import com.flowark.model.workflow.EntryPoint;
import com.flowark.model.workflow.WorkflowImportItem;
import com.flowark.model.workflow.WorkflowRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContractSerializationTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE)
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private JsonNode fixture(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contracts/" + name)) {
            return mapper.readTree(in);
        }
    }

    private void assertRoundTrip(String fixtureName, Class<?> type) throws IOException {
        JsonNode expected = fixture(fixtureName);
        Object value = mapper.treeToValue(expected, type);
        JsonNode actual = mapper.readTree(mapper.writeValueAsString(value));
        assertThat(actual.equals(expected)).as("round trip of %s", fixtureName).isTrue();
    }

    @Test
    void shouldRoundTripADialectWithItsExampleLinks() throws IOException {
        assertRoundTrip("dialect-info.json", DialectInfo.class);
        DialectInfo info = mapper.treeToValue(fixture("dialect-info.json"), DialectInfo.class);
        assertThat(info.examples()).singleElement().satisfies(e -> {
            assertThat(e.kind().name()).isEqualTo("LOG_SEARCH");
            assertThat(e.url()).startsWith(e.address());
        });
        assertThat(info.hostings()).extracting(h -> h.kind().value()).containsExactly("saas", "self_hosted");
        assertThat(info.hostings()).filteredOn(h -> h.defaultHosting()).singleElement()
                .satisfies(h -> assertThat(h.addressPatterns()).isEmpty());
    }

    @Test
    void shouldRoundTripWorkflowRequestAsCamelCase() throws IOException {
        assertRoundTrip("workflow-request.json", WorkflowRequest.class);
        WorkflowRequest request = mapper.treeToValue(fixture("workflow-request.json"), WorkflowRequest.class);
        assertThat(request.entryPoint().method()).isEqualTo(HttpMethod.POST);
        assertThat(request.connections().get(0).protocol()).isEqualTo(Protocol.HTTP);
        assertThat(request.connections().get(0).correlationMapping().downstreamField()).isEqualTo("paymentRef");
        assertThat(request.entryPoint().type()).isEqualTo(EntryType.HTTP);
    }

    @Test
    void shouldRoundTripAMessageEntryWithoutMethodAndTheNewProtocols() throws IOException {
        assertRoundTrip("workflow-request-message.json", WorkflowRequest.class);
        WorkflowRequest request = mapper.treeToValue(fixture("workflow-request-message.json"), WorkflowRequest.class);
        assertThat(request.entryPoint().type()).isEqualTo(EntryType.MESSAGE);
        assertThat(request.entryPoint().method()).isNull();
        assertThat(request.connections()).extracting(c -> c.protocol())
                .containsExactly(Protocol.CACHE_READ, Protocol.OBJECT_STORAGE_WRITE);
    }

    @Test
    void shouldReadAnEntryPointWithoutTypeAsHttpInput() throws IOException {
        EntryPoint entry = mapper.readValue("{\"systemId\":1,\"method\":\"GET\",\"endpoint\":\"/x\"}", EntryPoint.class);
        assertThat(entry.type()).isNull();
        assertThat(mapper.writeValueAsString(EntryType.DATABASE_TRIGGER)).isEqualTo("\"database_trigger\"");
    }

    @Test
    void shouldRoundTripPlatformRequestWithDefaultLocationFlag() throws IOException {
        assertRoundTrip("platform-request.json", PlatformRequest.class);
        PlatformRequest request = mapper.treeToValue(fixture("platform-request.json"), PlatformRequest.class);
        assertThat(request.locations().get(0).defaultLocation()).isTrue();
        assertThat(request.deploymentModel()).isEqualTo(DeploymentModel.CLOUD);
    }

    @Test
    void shouldReadVersionOnePlatformTypesAsTheirNewKindAndWriteOnlyNewValues() throws IOException {
        Map<String, PlatformType> legacy = Map.of("aks", PlatformType.KUBERNETES, "EKS", PlatformType.KUBERNETES,
                "gke", PlatformType.KUBERNETES, "lambda", PlatformType.SERVERLESS, "function", PlatformType.SERVERLESS,
                "ecs", PlatformType.CONTAINER_SERVICE, "linux", PlatformType.VIRTUAL_MACHINE,
                "weblogic", PlatformType.APPLICATION_SERVER, "tomcat", PlatformType.APPLICATION_SERVER,
                "kafka", PlatformType.EVENT_STREAMING);
        for (Map.Entry<String, PlatformType> e : legacy.entrySet()) {
            assertThat(mapper.readValue("\"" + e.getKey() + "\"", PlatformType.class)).isEqualTo(e.getValue());
        }
        assertThat(mapper.readValue("\"relational_database\"", PlatformType.class))
                .isEqualTo(PlatformType.RELATIONAL_DATABASE);
        assertThat(mapper.writeValueAsString(PlatformType.CONTAINER_SERVICE)).isEqualTo("\"container_service\"");
        assertThatThrownBy(() -> mapper.readValue("\"mainframe-cics\"", PlatformType.class))
                .isInstanceOf(IOException.class);
    }

    @Test
    void shouldRoundTripAnAttributeAssistTurnAndItsRequest() throws IOException {
        assertRoundTrip("attribute-assist-request.json", com.flowark.model.attributes.AttributeAssistRequest.class);
        assertRoundTrip("attribute-assist-result.json", com.flowark.model.attributes.AttributeAssistResult.class);
        com.flowark.model.attributes.AttributeAssistResult result = mapper.treeToValue(
                fixture("attribute-assist-result.json"), com.flowark.model.attributes.AttributeAssistResult.class);
        assertThat(result.changes().get(0).change().environmentId()).isEqualTo(3L);
        assertThat(result.changes().get(0).ownerName()).isEqualTo("AKS payments");
        assertThat(result.question()).isNull();
    }

    @Test
    void shouldRoundTripAnAttributeCheckAndItsRequest() throws IOException {
        assertRoundTrip("attribute-check-request.json", com.flowark.model.attributes.AttributeCheckRequest.class);
        assertRoundTrip("attribute-check-result.json", com.flowark.model.attributes.AttributeCheckResult.class);
        com.flowark.model.attributes.AttributeCheckResult result = mapper.treeToValue(
                fixture("attribute-check-result.json"), com.flowark.model.attributes.AttributeCheckResult.class);
        assertThat(result.checks()).hasSize(2);
        assertThat(result.checks().get(0).status()).isEqualTo(com.flowark.model.enums.AttributeCheckStatus.FOUND);
        assertThat(result.checks().get(0).count()).isEqualTo(42);
        assertThat(result.checks().get(1).status()).isEqualTo(com.flowark.model.enums.AttributeCheckStatus.NOT_CHECKED);
        assertThat(result.checks().get(1).durationMs()).isNull();
        assertThat(mapper.writeValueAsString(com.flowark.model.enums.AttributeCheckStatus.NOT_CHECKED))
                .isEqualTo("\"not_checked\"");
    }

    @Test
    void shouldRoundTripAnOnboardingPrompt() throws IOException {
        assertRoundTrip("onboarding-prompt-dto.json", OnboardingPromptDto.class);
        OnboardingPromptDto prompt = mapper.treeToValue(fixture("onboarding-prompt-dto.json"), OnboardingPromptDto.class);
        assertThat(prompt.runAfter()).isNull();
        assertThat(prompt.order()).isEqualTo(1);
        assertThat(prompt.cursorFileName()).isEqualTo("flowark-product-discovery.mdc");
        assertThat(prompt.cursorBytes()).isEqualTo(149686L);
        // a prompt listed without a Cursor form (an older index) still reads
        OnboardingPromptDto older = mapper.readValue("{\"name\":\"x\",\"order\":1,\"copilotBytes\":1}",
                OnboardingPromptDto.class);
        assertThat(older.cursorFileName()).isNull();
        assertThat(older.cursorBytes()).isNull();
    }

    @Test
    void shouldRoundTripTheExportStatusAndPreview() throws IOException {
        assertRoundTrip("export-status-dto.json", ExportStatusDto.class);
        assertRoundTrip("export-preview-dto.json", ExportPreviewDto.class);
        ExportPreviewDto preview = mapper.treeToValue(fixture("export-preview-dto.json"), ExportPreviewDto.class);
        assertThat(preview.target()).isEqualTo(ExportTarget.POSTGRESQL);
        assertThat(preview.content()).isEqualTo(ExportContent.DATA);
        assertThat(preview.tableCounts()).hasSize(3);
    }

    @Test
    void shouldReadExportTargetsAndContentByTheirLowercaseWireValue() {
        assertThat(ExportTarget.parse("MySQL")).isEqualTo(ExportTarget.MYSQL);
        assertThat(ExportTarget.parse(" oracle ")).isEqualTo(ExportTarget.ORACLE);
        assertThat(ExportContent.parse("full")).isEqualTo(ExportContent.FULL);
        assertThat(ExportTarget.fromValue(null)).isNull();
        assertThatThrownBy(() -> ExportTarget.parse("sqlite")).hasMessageContaining("postgresql").hasMessageContaining("sqlite");
        assertThatThrownBy(() -> ExportContent.parse("all")).hasMessageContaining("data").hasMessageContaining("full");
    }

    @Test
    void shouldRoundTripErrorResponseEnvelope() throws IOException {
        assertRoundTrip("error-response.json", ErrorResponse.class);
    }

    @Test
    void shouldRoundTripInvestigationResult() throws IOException {
        assertRoundTrip("investigation-result.json", InvestigationResult.class);
        InvestigationResult result = mapper.treeToValue(fixture("investigation-result.json"), InvestigationResult.class);
        assertThat(result.links().get(0).systemType()).isEqualTo("application");
        assertThat(result.dashboards().get(0).ownerType()).isEqualTo("platform");
    }

    @Test
    void shouldRoundTripOrganization() throws IOException {
        assertRoundTrip("organization-dto.json", OrganizationDto.class);
    }

    @Test
    void shouldRoundTripProductScopeWithOverrides() throws IOException {
        assertRoundTrip("product-scope.json", ProductScopeDto.class);
        ProductScopeDto scope = mapper.treeToValue(fixture("product-scope.json"), ProductScopeDto.class);
        assertThat(scope.environments().get(1).attributes().get(0).fields().get(0).name()).isEqualTo("index");
        assertThat(scope.tools().get(1).used()).isFalse();
        assertThat(scope.platforms().get(1).privateToProduct()).isTrue();
    }

    @Test
    void shouldRoundTripPlatformWithOwnerAndUsage() throws IOException {
        assertRoundTrip("platform-dto.json", PlatformDto.class);
        PlatformDto platform = mapper.treeToValue(fixture("platform-dto.json"), PlatformDto.class);
        assertThat(platform.ownerProductId()).isEqualTo(3L);
        assertThat(platform.organizationId()).isEqualTo(1L);
    }

    @Test
    void shouldRoundTripDefinitionRequest() throws IOException {
        assertRoundTrip("definition-request.json", DefinitionRequest.class);
        DefinitionRequest request = mapper.treeToValue(fixture("definition-request.json"), DefinitionRequest.class);
        assertThat(request.mode().value()).isEqualTo("sync");
        assertThat(request.prune()).isTrue();
    }

    @Test
    void shouldRoundTripDefinitionPreviewWithDeletes() throws IOException {
        assertRoundTrip("definition-preview.json", DefinitionPreview.class);
        DefinitionPreview preview = mapper.treeToValue(fixture("definition-preview.json"), DefinitionPreview.class);
        assertThat(preview.items().get(1).action().value()).isEqualTo("delete");
        assertThat(preview.missingSystems()).containsExactly("refund-svc");
    }

    @Test
    void shouldRoundTripProductWithOrganizationAndChosenSubset() throws IOException {
        assertRoundTrip("product-dto.json", ProductDto.class);
        ProductDto product = mapper.treeToValue(fixture("product-dto.json"), ProductDto.class);
        assertThat(product.organizationId()).isEqualTo(1L);
        assertThat(product.toolIds()).containsExactly(1L, 4L);
    }

    @Test
    void shouldSerializeEnumsAsLowercaseWireValues() {
        assertThat(mapper.valueToTree(DeploymentModel.ON_PREM).asText()).isEqualTo("on-prem");
        assertThat(mapper.valueToTree(Protocol.IBM_MQ).asText()).isEqualTo("ibm_mq");
        assertThat(mapper.valueToTree(HttpMethod.PATCH).asText()).isEqualTo("PATCH");
    }

    @Test
    void shouldIgnoreUnknownPropertiesOnImportedWorkflows() throws IOException {
        WorkflowImportItem item = mapper.readValue(
                "{\"name\":\"w\",\"systems\":[\"a\"],\"unexpected\":true}", WorkflowImportItem.class);
        assertThat(item.name()).isEqualTo("w");
    }
}
