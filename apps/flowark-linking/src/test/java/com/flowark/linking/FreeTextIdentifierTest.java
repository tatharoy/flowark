package com.flowark.linking;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** An object id is searched as plain text in the log message when no field carries it; correlation ids keep their field. */
class FreeTextIdentifierTest {

    private final LinkBuilder builder = new LinkBuilder(EngineTestSupport.registry());

    private BuildRequest.Builder request(String vendor) {
        return BuildRequest.builder(LinkKind.LOG_SEARCH).vendor(vendor).address("https://t.example.com")
                .window(Instant.parse("2026-11-09T10:00:00Z"), Instant.parse("2026-11-09T11:00:00Z"));
    }

    private static ResolvedField field(String name, String value, AttributeRole role) {
        return new ResolvedField(name, value, role);
    }

    @Test
    void shouldSearchAnObjectIdWithNoMappedFieldAsFreeTextAndSayIt() {
        Built built = builder.build(request("freetext").fields(List.of(field("svc", "gateway", null)))
                .identifier(new Identifier(AttributeRole.OBJECT_ID, "ORD-1")).build());
        assertThat(built.query()).isEqualTo("svc == \"gateway\" and contains(msg, \"ORD-1\")");
        assertThat(built.warnings()).containsExactly(LinkBuilder.FREE_TEXT_WARNING);
    }

    @Test
    void shouldEscapeTheFreeTextValue() {
        Built built = builder.build(request("freetext").identifier(new Identifier(AttributeRole.OBJECT_ID, "a\"b")).build());
        assertThat(built.query()).isEqualTo("contains(msg, \"a\\\"b\")");
    }

    @Test
    void shouldUseAMappedObjectIdFieldWithoutAWarning() {
        Built built = builder.build(request("freetext").fields(List.of(field("orderId", "{identifier}",
                AttributeRole.OBJECT_ID))).identifier(new Identifier(AttributeRole.OBJECT_ID, "ORD-1")).build());
        assertThat(built.query()).isEqualTo("orderId == \"ORD-1\"");
        assertThat(built.warnings()).isEmpty();
    }

    @Test
    void shouldUseTheDialectsStandardObjectIdFieldWhenItHasOne() {
        Built built = builder.build(request("freetextobj").identifier(new Identifier(AttributeRole.OBJECT_ID, "ORD-1")).build());
        assertThat(built.query()).isEqualTo("objId == \"ORD-1\"");
        assertThat(built.warnings()).isEmpty();
    }

    @Test
    void shouldKeepTheCorrelationFieldForACorrelationId() {
        Built built = builder.build(request("freetext").identifier(new Identifier(AttributeRole.CORRELATION_ID, "c-1")).build());
        assertThat(built.query()).isEqualTo("corrId == \"c-1\"");
        assertThat(built.warnings()).isEmpty();
    }

    @Test
    void shouldKeepTheOldFieldForADialectWithoutFreeText() {
        Built built = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("demo").address("https://t.example.com")
                .window(Instant.parse("2026-11-09T10:00:00Z"), Instant.parse("2026-11-09T11:00:00Z"))
                .identifier(new Identifier(AttributeRole.CORRELATION_ID, "z")).build());
        assertThat(built.warnings()).isEmpty();
    }
}
