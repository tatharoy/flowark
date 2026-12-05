package com.flowark.dialects;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.linking.Built;
import com.flowark.linking.BuildRequest;
import com.flowark.linking.Dialect;
import com.flowark.linking.DialectRegistry;
import com.flowark.linking.LinkBuilder;
import com.flowark.linking.ResolvedField;
import com.flowark.model.enums.AttributeRole;
import com.flowark.model.enums.LinkKind;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * A log search built without an identifier (a question about a system or a workflow, not about one id) must be a valid
 * query in the tool's own syntax for every shipped dialect: scope filters only, never an empty {@code filter}, a dangling
 * operator or an unfilled placeholder. With errors only it adds the tool's error level.
 */
class NoIdentifierQueriesTest {

    private static final Pattern DANGLING = Pattern.compile(
            "(?i)(\\bfilter|\\bsearch|\\bwhere|\\band|\\bor|\\|=?|&&|\\(|,)\\s*$");

    private final DialectRegistry registry = DialectRegistry.load();
    private final LinkBuilder builder = new LinkBuilder(registry);

    private List<Dialect> logSearchDialects() {
        return registry.allVersions().stream().filter(d -> d.kind(LinkKind.LOG_SEARCH).isPresent()
                // the generic dialect is only a link template: there is no query to run
                && !"generic".equals(d.vendor())).toList();
    }

    private Built build(Dialect d, List<ResolvedField> fields, boolean errorsOnly) {
        return builder.build(BuildRequest.builder(LinkKind.LOG_SEARCH).vendor(d.vendor() + "@" + d.major())
                .address("https://t.example.com").fields(fields).errorsOnly(errorsOnly)
                .window(Instant.parse("2026-11-09T10:00:00Z"), Instant.parse("2026-11-09T11:00:00Z")).build());
    }

    private static final List<ResolvedField> SERVICE = List.of(new ResolvedField("service.name", "order-gateway",
            AttributeRole.SERVICE));

    private void assertWellFormed(Dialect d, Built built, String what) {
        String label = d.vendor() + "@" + d.major() + " " + what;
        assertThat(built.query()).as(label).isNotNull().isNotBlank();
        assertThat(built.query()).as(label).doesNotContain("{{").doesNotContain("}}{{");
        assertThat(DANGLING.matcher(built.query()).find()).as(label + " must not end in an operator or an empty filter: "
                + built.query()).isFalse();
        // {{datasource}} and the like are tool variables the caller fills; the query and the identifier never leave a placeholder
        assertThat(built.url()).as(label + " url").isNotNull().doesNotContain("{{query").doesNotContain("{{filters")
                .doesNotContain("{{identifier");
    }

    @Test
    void shouldBuildAValidQueryWithNoFieldsAndNoIdentifierForEveryDialect() {
        assertThat(logSearchDialects()).hasSizeGreaterThanOrEqualTo(8);
        for (Dialect d : logSearchDialects()) {
            assertWellFormed(d, build(d, List.of(), false), "with no fields");
        }
    }

    @Test
    void shouldBuildAValidQueryWithAServiceFilterAndNoIdentifierForEveryDialect() {
        for (Dialect d : logSearchDialects()) {
            Built built = build(d, SERVICE, false);
            assertWellFormed(d, built, "with a service filter");
        }
    }

    @Test
    void shouldAddTheErrorLevelWithErrorsOnlyAndStayValidForEveryDialect() {
        for (Dialect d : logSearchDialects()) {
            for (List<ResolvedField> fields : List.of(List.<ResolvedField>of(), SERVICE)) {
                Built built = build(d, fields, true);
                assertWellFormed(d, built, "errors only, " + fields.size() + " field(s)");
                if (!d.errorValues().isEmpty()) {
                    String query = built.query().toLowerCase(Locale.ROOT);
                    assertThat(d.errorValues().stream().anyMatch(v -> query.contains(v.toLowerCase(Locale.ROOT))))
                            .as(d.vendor() + "@" + d.major() + " errors only must name its error level: " + built.query())
                            .isTrue();
                }
            }
        }
    }

    @Test
    void shouldNotLeaveAnEmptyFilterInDynatraceDql() {
        Dialect d = registry.find("dynatrace@2");
        assertThat(build(d, List.of(), false).query()).isEqualTo("fetch logs");
        assertThat(build(d, SERVICE, false).query()).isEqualTo("fetch logs | filter service.name == \"order-gateway\"");
        assertThat(build(d, SERVICE, true).query())
                .isEqualTo("fetch logs | filter service.name == \"order-gateway\" and loglevel == \"ERROR\"");
        assertThat(build(d, List.of(), true).query()).isEqualTo("fetch logs | filter loglevel == \"ERROR\"");
    }

    @Test
    void shouldNotLeaveAnEmptyFilterInCloudWatchInsights() {
        Dialect d = registry.find("aws-cloudwatch");
        assertThat(build(d, List.of(), false).query()).isEqualTo("fields @timestamp, @message");
        assertThat(build(d, List.of(), true).query()).isEqualTo("fields @timestamp, @message | filter level = \"ERROR\"");
    }
}
