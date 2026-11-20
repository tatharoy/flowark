package com.flowark.linking;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import com.flowark.model.enums.MissingReason;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LinkBuilderTest {

    private static final Instant FROM = Instant.parse("2026-11-09T10:00:00Z");
    private static final Instant TO = Instant.parse("2026-11-09T11:00:00Z");
    private final LinkBuilder builder = new LinkBuilder(EngineTestSupport.registry());

    private BuildRequest.Builder demo(LinkKind kind) {
        return BuildRequest.builder(kind).vendor("demo").address("https://t.example.com/").window(FROM, TO);
    }

    private static ResolvedField f(String name, String value, AttributeRole role) {
        return new ResolvedField(name, value, role);
    }

    @Test
    void shouldBuildQueryAndUrlFromFieldsAndIdentifier() {
        Built built = builder.build(demo(LinkKind.LOG_SEARCH).fields(List.of(f("app", "pay", null)))
                .identifier(new Identifier(null, "id 1")).build());
        assertThat(built.query()).isEqualTo("find app:'pay' & correlationId:'id 1'");
        assertThat(built.url()).startsWith("https://t.example.com/s/main?q=find%20app%3A%27pay%27")
                .contains("&a=1794218400&b=1794222000&f=");
        assertThat(built.filters()).isEqualTo("app:'pay'");
        assertThat(built.used()).extracting(ResolvedField::name).containsExactly("app");
    }

    @Test
    void shouldEscapeQuotesAsTheDialectSays() {
        Built built = builder.build(demo(LinkKind.LOG_SEARCH).fields(List.of(f("t", "it's", null))).build());
        assertThat(built.query()).isEqualTo("find t:'it''s'");
    }

    @Test
    void shouldSearchSeveralValuesOfAWhereToSearchFieldTogether() {
        Built built = builder.build(demo(LinkKind.LOG_SEARCH).fields(List.of(f("index", "a", AttributeRole.INDEX),
                f("index", "b", AttributeRole.INDEX), f("x", "1", null))).build());
        assertThat(built.query()).isEqualTo("find [index:'a' | index:'b'] & x:'1'");
    }

    @Test
    void shouldLeaveOutExcludedFieldsAndIdentifierRoleFields() {
        Built built = builder.build(demo(LinkKind.LOG_SEARCH).fields(List.of(f("a", "1", null), f("b", "2", null),
                f("cid", "{identifier}", AttributeRole.CORRELATION_ID))).excluded(Set.of("b"))
                .identifier(new Identifier(AttributeRole.CORRELATION_ID, "z")).build());
        assertThat(built.query()).isEqualTo("find a:'1' & cid:'z'");
    }

    @Test
    void shouldUseTheVendorFieldNameForTheErrorLevelAndSeveralValues() {
        Built built = builder.build(demo(LinkKind.LOG_SEARCH).errorsOnly(true).build());
        assertThat(built.query()).isEqualTo("find [sev:'bad' | sev:'worse']");
        assertThat(builder.build(demo(LinkKind.LOG_SEARCH).build()).query()).isEqualTo("find");
    }

    @Test
    void shouldReportMissingReasonsInsteadOfGuessing() {
        assertThat(builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("demo").build()).missing())
                .isEqualTo(MissingReason.NO_ADDRESS_IN_ENVIRONMENT);
        assertThat(builder.build(demo(LinkKind.PROBLEMS).build()).missing()).isEqualTo(MissingReason.KIND_NOT_SUPPORTED);
        assertThat(builder.build(demo(LinkKind.TRACE).build()).missing()).isEqualTo(MissingReason.IDENTIFIER_REQUIRED);
        assertThat(builder.build(demo(LinkKind.SERVICE).build()).missing()).isEqualTo(MissingReason.NEEDS_ATTRIBUTES);
        assertThat(builder.build(demo(LinkKind.LOG_SEARCH).identifier(new Identifier(AttributeRole.OBJECT_ID, "p"))
                .build()).missing()).isEqualTo(MissingReason.IDENTIFIER_REQUIRED);
    }

    @Test
    void shouldTakeTheServiceFromAFieldWithThatRole() {
        Built built = builder.build(demo(LinkKind.SERVICE).fields(List.of(f("anything", "pay svc", AttributeRole.SERVICE)))
                .build());
        assertThat(built.url()).isEqualTo("https://t.example.com/svc/pay%20svc");
        assertThat(built.query()).isEqualTo("service pay svc");
    }

    @Test
    void shouldKeepUnknownPlaceholdersLiteralAndReportThem() {
        Built built = builder.build(demo(LinkKind.TRACE).identifier(new Identifier(null, "c-1")).build());
        assertThat(built.unresolved()).containsExactly("nope");
        assertThat(built.url()).contains("{{nope}}");
    }

    @Test
    void shouldFallBackToTheGenericDialectForUnknownVendors() {
        Built built = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("acme").address("https://a.example.com")
                .fields(List.of(f("k", "v", null))).build());
        assertThat(built.url()).isEqualTo("https://a.example.com");
        assertThat(built.query()).isEqualTo("k=\"v\"");
    }

    @Test
    void shouldUseTheToolsOwnPatternWithPercentEncodedValues() {
        Built built = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("demo")
                .toolPattern("{{base_url}}/q?x={{identifier}}&v={{var.team}}").address("https://a.example.com/")
                .variables(Map.of("team", "a b")).identifier(new Identifier(null, "i/1")).build());
        assertThat(built.url()).isEqualTo("https://a.example.com/q?x=i%2F1&v=a%20b");
        assertThat(built.used()).isEmpty();
    }

    @Test
    void shouldWriteWorkflowWideSearchesWithSharedClausesOnce() {
        ResolvedField shared = f("i", "p", null);
        Built built = builder.build(demo(LinkKind.LOG_SEARCH).groups(List.of(
                List.of(shared, f("a", "1", null)), List.of(shared, f("a", "2", null)))).build());
        assertThat(built.query()).isEqualTo("find i:'p' & [a:'1' | a:'2']");
    }

    private BuildRequest.Builder prefixed() {
        return BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("prefixed").address("https://t.example.com").window(FROM, TO);
    }

    @Test
    void shouldFillPlaceholdersInTheQueryPrefix() {
        Built one = builder.build(prefixed().fields(List.of(f("service", "order-gateway", AttributeRole.SERVICE)))
                .identifier(new Identifier(AttributeRole.CORRELATION_ID, "id-1")).build());
        assertThat(one.query()).isEqualTo("{app=~\"order-gateway\"} |= \"id-1\"");

        Built several = builder.build(prefixed().services(List.of("a", "b")).build());
        assertThat(several.query()).isEqualTo("{app=~\"a|b\"}");
    }

    @Test
    void shouldFallBackToTheDialectsDefaultVariablesAndLetTheToolOverrideThem() {
        Built none = builder.build(prefixed().identifier(new Identifier(AttributeRole.OBJECT_ID, "x")).build());
        assertThat(none.query()).isEqualTo("{app=~\".+\"} |= \"x\"");

        Built renamed = builder.build(prefixed().variables(Map.of("label", "service")).build());
        assertThat(renamed.query()).isEqualTo("{service=~\".+\"}");
    }

    @Test
    void shouldKeepAttributesOutOfTheQueryWhenTheDialectNamesNoFieldRoles() {
        Built built = builder.build(prefixed().fields(List.of(f("namespace", "prod", null),
                f("service", "pay", AttributeRole.SERVICE))).build());
        assertThat(built.query()).isEqualTo("{app=~\"pay\"}");
        assertThat(built.filters()).isNull();
    }

    @Test
    void shouldEscapeQuotesAndBackslashesOfTheIdentifierInTheQueryAndAgainstJsonInTheUrl() {
        Built built = builder.build(prefixed().identifier(new Identifier(AttributeRole.CORRELATION_ID, "a\"b\\c")).build());
        assertThat(built.query()).isEqualTo("{app=~\".+\"} |= \"a\\\"b\\\\c\"");
        assertThat(built.url()).isEqualTo("https://t.example.com/x?j=%22"
                + "%7Bapp%3D%7E%5C%22.%2B%5C%22%7D%20%7C%3D%20%5C%22a%5C%5C%5C%22b%5C%5C%5C%5Cc%5C%22%22");
    }

    @Test
    void shouldWriteTheQuerySuffixAfterTheLastClause() {
        BuildRequest.Builder braced = BuildRequest.builder(LinkKind.TRACE).vendor("braced").address("https://t.example.com")
                .window(FROM, TO);
        Built byCorrelation = builder.build(braced.identifier(new Identifier(AttributeRole.CORRELATION_ID, "c-1")).build());
        assertThat(byCorrelation.query()).isEqualTo("{ span.correlationId = \"c-1\" }");
        assertThat(byCorrelation.url()).isEqualTo("https://t.example.com/t?q=%7B%20span.correlationId%20%3D%20%22c-1%22%20%7D");

        Built byObject = builder.build(BuildRequest.builder(LinkKind.TRACE).vendor("braced").address("https://t.example.com")
                .identifier(new Identifier(AttributeRole.OBJECT_ID, "o-9")).build());
        assertThat(byObject.query()).isEqualTo("{ span.objectId = \"o-9\" }");
    }

    @Test
    void shouldPickAPinnedVersionAndAliases() {
        assertThat(builder.registry().find("dm").vendor()).isEqualTo("demo");
        assertThat(builder.registry().find("demo@2").version()).isEqualTo("2.1.0");
        assertThat(builder.registry().lookup("demo@9")).isEmpty();
        assertThat(builder.registry().find("demo@x").vendor()).isEqualTo("generic");
    }
}
