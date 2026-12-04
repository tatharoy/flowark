package com.flowark.linking;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** With search anywhere the identifier is looked for in its field OR as free text, in one query. */
class SearchAnywhereTest {

    private final LinkBuilder builder = new LinkBuilder(EngineTestSupport.registry());

    private BuildRequest.Builder request(String vendor, AttributeRole role) {
        return BuildRequest.builder(LinkKind.LOG_SEARCH).vendor(vendor).address("https://t.example.com")
                .window(Instant.parse("2026-11-09T10:00:00Z"), Instant.parse("2026-11-09T11:00:00Z"))
                .identifier(new Identifier(role, "ORD-1")).searchAnywhere(true);
    }

    private static ResolvedField field(String name, String value, AttributeRole role) {
        return new ResolvedField(name, value, role);
    }

    @Test
    void shouldSearchTheDefaultFieldOrFreeTextInOneQuery() {
        Built built = builder.build(request("freetext", AttributeRole.CORRELATION_ID).build());
        assertThat(built.query()).isEqualTo("(corrId == \"ORD-1\" OR contains(msg, \"ORD-1\"))");
        assertThat(built.warnings()).containsExactly(LinkBuilder.ANYWHERE_WARNING);
    }

    @Test
    void shouldBuildTheSameQueryWhateverKindTheIdentifierWasTypedAs() {
        Built correlation = builder.build(request("freetext", AttributeRole.CORRELATION_ID).build());
        Built object = builder.build(request("freetext", AttributeRole.OBJECT_ID).build());
        assertThat(object.query()).isEqualTo(correlation.query());
        assertThat(object.url()).isEqualTo(correlation.url());
    }

    @Test
    void shouldKeepOtherFiltersAndGuardTheIdentifierClause() {
        Built built = builder.build(request("freetext", AttributeRole.OBJECT_ID)
                .fields(List.of(field("svc", "gateway", null))).build());
        assertThat(built.query()).isEqualTo("svc == \"gateway\" and (corrId == \"ORD-1\" OR contains(msg, \"ORD-1\"))");
    }

    @Test
    void shouldIncludeBothMappedFieldsWhenBothRolesAreMapped() {
        Built built = builder.build(request("freetext", AttributeRole.OBJECT_ID).fields(List.of(
                field("orderId", "{identifier}", AttributeRole.OBJECT_ID),
                field("cid", "{identifier}", AttributeRole.CORRELATION_ID))).build());
        assertThat(built.query()).isEqualTo("(cid == \"ORD-1\" OR orderId == \"ORD-1\" OR contains(msg, \"ORD-1\"))");
    }

    @Test
    void shouldIncludeTheDialectsStandardObjectIdFieldToo() {
        Built built = builder.build(request("freetextobj", AttributeRole.CORRELATION_ID).build());
        assertThat(built.query())
                .isEqualTo("(corrId == \"ORD-1\" OR objId == \"ORD-1\" OR contains(msg, \"ORD-1\"))");
    }

    @Test
    void shouldEscapeTheValueInEveryAlternative() {
        Built built = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("freetext").address("https://t.example.com")
                .identifier(new Identifier(AttributeRole.OBJECT_ID, "a\"b")).searchAnywhere(true).build());
        assertThat(built.query()).isEqualTo("(corrId == \"a\\\"b\" OR contains(msg, \"a\\\"b\"))");
    }

    @Test
    void shouldKeepTheFieldAndWarnWhenTheDialectHasNoFreeTextSearch() {
        Built built = builder.build(request("demo", AttributeRole.CORRELATION_ID).build());
        assertThat(built.query()).isEqualTo("find correlationId:'ORD-1'");
        assertThat(built.warnings()).containsExactly(LinkBuilder.FIELD_ONLY_WARNING);
    }

    @Test
    void shouldTreatALineFilterDialectAsFreeTextAlready() {
        Built built = builder.build(request("prefixed", AttributeRole.OBJECT_ID).build());
        assertThat(built.query()).endsWith("|= \"ORD-1\"").doesNotContain(" OR ");
        assertThat(built.warnings()).containsExactly(LinkBuilder.ANYWHERE_WARNING);
    }

    @Test
    void shouldChangeNothingWhenSearchAnywhereIsOff() {
        Built built = builder.build(request("freetext", AttributeRole.OBJECT_ID).searchAnywhere(false).build());
        assertThat(built.query()).isEqualTo("contains(msg, \"ORD-1\")");
        assertThat(built.warnings()).containsExactly(LinkBuilder.FREE_TEXT_WARNING);
    }

    @Test
    void shouldLeaveOtherLinkKindsAlone() {
        Built built = builder.build(BuildRequest.builder(LinkKind.TRACE).vendor("freetext").address("https://t.example.com")
                .identifier(new Identifier(AttributeRole.CORRELATION_ID, "c-1")).searchAnywhere(true).build());
        assertThat(built.warnings()).doesNotContain(LinkBuilder.ANYWHERE_WARNING);
    }
}
