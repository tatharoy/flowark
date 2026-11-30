package com.flowark.linking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowark.model.enums.HostingKind;
import com.flowark.model.enums.LinkKind;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The tool's address picks the hosting, and so the dialect file; a pin still wins. */
class HostingTest {

    private static final String SAAS = """
            formatVersion: 1
            vendor: acme
            version: 2.0.0
            hostings:
              - { id: saas, kind: saas, label: Acme SaaS, default: true, addresses: ['\\.acme\\.io(/|$)'] }
            links:
              log_search: { url: { pattern: "{{base_url}}/new", encoding: none } }
            """;

    private static final String MANAGED = """
            formatVersion: 1
            vendor: acme
            version: 3.0.0
            hostings:
              - { id: managed, kind: self_hosted, label: Acme Managed, note: not verified, addresses: ['/e/[^/]+/?$'] }
            links:
              log_search: { url: { pattern: "{{base_url}}/classic", encoding: none } }
            """;

    private static final String HEAD = "formatVersion: 1\nvendor: x\nversion: 1.0.0\nlinks: {log_search: {}}\n";

    private final DialectRegistry registry = DialectRegistry.of(List.of(EngineTestSupport.dialect(EngineTestSupport.GENERIC),
            EngineTestSupport.dialect(SAAS), EngineTestSupport.dialect(MANAGED)));

    @Test
    void shouldPickTheFileWhoseHostingMatchesTheAddress() {
        DialectRegistry.Resolved managed = registry.resolve("acme", "https://dt.corp.example/e/env-1");
        assertThat(managed.dialect().major()).isEqualTo(3);
        assertThat(managed.hosting().label()).isEqualTo("Acme Managed");
        assertThat(managed.hosting().kind()).isEqualTo(HostingKind.SELF_HOSTED);
        assertThat(managed.hosting().note()).isEqualTo("not verified");
        DialectRegistry.Resolved saas = registry.resolve("acme", "https://tenant.ACME.io");
        assertThat(saas.dialect().major()).isEqualTo(2);
        assertThat(saas.hosting().id()).isEqualTo("saas");
    }

    @Test
    void shouldUseTheDefaultHostingWhenNothingMatchesNotTheNewestFile() {
        assertThat(registry.resolve("acme", "https://somewhere.example").dialect().major()).isEqualTo(2);
        assertThat(registry.resolve("acme", null).hosting().id()).isEqualTo("saas");
        assertThat(registry.find("acme").major()).isEqualTo(2);
        assertThat(registry.all()).extracting(Dialect::major).containsExactly(2);
    }

    @Test
    void shouldLetAPinWin() {
        DialectRegistry.Resolved pinned = registry.resolve("acme@3", "https://tenant.acme.io");
        assertThat(pinned.dialect().major()).isEqualTo(3);
        assertThat(pinned.hosting()).isNull();
        assertThat(registry.resolve("unknown", "https://x").dialect().vendor()).isEqualTo("generic");
        assertThat(registry.resolve("unknown", "https://x").hosting()).isNull();
    }

    @Test
    void shouldListEveryHostingOfAVendorNewestFileFirst() {
        assertThat(registry.hostings("acme")).extracting(r -> r.hosting().id()).containsExactly("managed", "saas");
        assertThat(registry.hostings("nobody")).isEmpty();
    }

    @Test
    void shouldBuildTheLinkOfTheHostingTheAddressMatches() {
        LinkBuilder builder = new LinkBuilder(registry);
        Instant now = Instant.parse("2026-11-09T10:00:00Z");
        Built classic = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("acme")
                .address("https://dt.corp.example/e/env-1").window(now, now).build());
        assertThat(classic.url()).isEqualTo("https://dt.corp.example/e/env-1/classic");
        Built modern = builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor("acme")
                .address("https://tenant.acme.io").window(now, now).build());
        assertThat(modern.url()).isEqualTo("https://tenant.acme.io/new");
    }

    @Test
    void shouldRejectBadHostings() {
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "hostings: [{id: a, kind: cloudy, label: A, default: true}]"))
                .hasMessageContaining("kind must be saas or self_hosted");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "hostings: [{id: a, kind: saas, label: A}]"))
                .hasMessageContaining("needs addresses or default: true");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "hostings: [{id: a, kind: saas, label: A, addresses: ['(']}]"))
                .hasMessageContaining("invalid address pattern");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "hostings: [{id: a, kind: saas, label: A, default: true},"
                + " {id: b, kind: saas, label: B, default: true}]")).hasMessageContaining("only one hosting");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "hostings: [{kind: saas, label: A, default: true}]"))
                .hasMessageContaining("missing id");
        assertThat(new Hosting("a", HostingKind.SAAS, "A", null, List.of("x"), false).matches(" ")).isFalse();
    }
}
