package com.flowark.linking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UrlEncodingAndDialectTest {

    private static final String HEAD = "formatVersion: 1\nvendor: x\nversion: 1.0.0\n";

    @Test
    void shouldEncodeForQueryRisonAndAwsConsole() {
        assertThat(UrlEncoding.QUERY.encode("a b&c")).isEqualTo("a%20b%26c");
        assertThat(UrlEncoding.NONE.encode("a b")).isEqualTo("a b");
        assertThat(UrlEncoding.RISON.encode("it's!")).isEqualTo("'it!'s!!'");
        assertThat(UrlEncoding.AWS_CONSOLE.encode("a b|c")).isEqualTo("a*20b*7Cc");
        assertThat(UrlEncoding.parse(null)).isEqualTo(UrlEncoding.QUERY);
        assertThat(UrlEncoding.parse("aws_console")).isEqualTo(UrlEncoding.AWS_CONSOLE);
    }

    @Test
    void shouldEscapeForAJsonStringThenPercentEncode() {
        assertThat(UrlEncoding.JSON.encode("a \"b\" \\ c")).isEqualTo("a%20%5C%22b%5C%22%20%5C%5C%20c");
        assertThat(UrlEncoding.JSON.encode("x\ny\tz")).isEqualTo("x%5Cny%5Ctz");
        assertThat(UrlEncoding.JSON.encode("\u0001")).isEqualTo("%5Cu0001");
        assertThat(UrlEncoding.parse("json")).isEqualTo(UrlEncoding.JSON);
    }

    @Test
    void shouldFormatTimes() {
        Instant t = Instant.parse("2026-11-09T10:00:00.789Z");
        assertThat(TimeStyle.EPOCH_SECONDS.format(t)).isEqualTo("1794218400");
        assertThat(TimeStyle.EPOCH_MILLIS.format(t)).isEqualTo("1794218400789");
        assertThat(TimeStyle.ISO8601.format(t)).isEqualTo("2026-11-09T10:00:00Z");
        assertThat(TimeStyle.parse("")).isEqualTo(TimeStyle.ISO8601);
    }

    @Test
    void shouldFillPatternsAndFlagUnknownPlaceholders() {
        UrlTemplate.Filled filled = UrlTemplate.fill("{{base_url}}/x?q={{q}}&r={{region}}",
                Map.of("base_url", "https://h/", "q", "a b"), UrlEncoding.QUERY);
        assertThat(filled.url()).isEqualTo("https://h/x?q=a%20b&r={{region}}");
        assertThat(filled.unresolved()).containsExactly("region");
        assertThat(UrlTemplate.placeholders("{{a}}{{b.c}}{{a}}")).containsExactly("a", "b.c");
    }

    @Test
    void shouldRejectInvalidDialectFilesWithTheFileAndProblem() {
        assertThatThrownBy(() -> EngineTestSupport.dialect("formatVersion: 2\nvendor: x\nversion: 1.0.0\n"))
                .isInstanceOf(DialectException.class).hasMessageContaining("test: unsupported formatVersion 2");
        assertThatThrownBy(() -> EngineTestSupport.dialect("formatVersion: 1\nvendor: x\nversion: one\nlinks: {a: {}}\n"))
                .hasMessageContaining("version must look like 1.0.0");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "links: {nope: {}}\n"))
                .hasMessageContaining("unknown link kind 'nope'");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "links:\n  log_search: { identifierRoles: [wrong] }\n"))
                .hasMessageContaining("unknown role 'wrong'");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "links:\n  log_search: { url: { encoding: zip } }\n"))
                .hasMessageContaining("unknown time style or url encoding");
        assertThatThrownBy(() -> EngineTestSupport.dialect("formatVersion: 1\nversion: 1.0.0\nlinks: {a: {}}\n"))
                .hasMessageContaining("missing vendor");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD + "links:\n  log_search: { clause: { escape: { ab: c } } }\n"))
                .hasMessageContaining("one character");
        assertThatThrownBy(() -> EngineTestSupport.dialect(HEAD)).hasMessageContaining("at least one link kind");
    }

    @Test
    void shouldRequireTheGenericDialect() {
        assertThatThrownBy(() -> DialectRegistry.of(List.of(EngineTestSupport.dialect(EngineTestSupport.DEMO))))
                .isInstanceOf(DialectException.class).hasMessageContaining("generic dialect is missing");
    }

    @Test
    void shouldLoadExtraDialectsFromAFolderAndSkipBadFiles(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("good.yaml"),
                EngineTestSupport.DEMO.replace("vendor: demo", "vendor: extra").replace("aliases: [dm]", "aliases: []"));
        Files.writeString(dir.resolve("bad.yaml"), "formatVersion: 9\n");
        Files.writeString(dir.resolve("skipped.examples.yaml"), "not: a dialect");
        Files.writeString(dir.resolve("generic.yaml"), EngineTestSupport.GENERIC);
        DialectRegistry registry = DialectRegistry.loadFolderOnly(dir);
        assertThat(registry.find("extra").vendor()).isEqualTo("extra");
        assertThat(registry.all()).extracting(Dialect::vendor).containsExactly("extra");
        assertThatThrownBy(() -> DialectRegistry.loadFolderOnly(dir.resolve("missing-folder")))
                .hasMessageContaining("generic dialect is missing");
    }
}
