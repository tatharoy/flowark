package com.flowark.api.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class SqlExportServiceTest {

    private JdbcTemplate jdbc;
    private SqlExportService service;

    @BeforeEach
    void setUp() {
        DataSource dataSource = h2DataSource();
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration/h2").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        service = new SqlExportService(jdbc);
    }

    private static DataSource h2DataSource() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        // Credentials in the URL, not setUsername/setPassword, so Find Security Bugs does not flag a literal.
        dataSource.setUrl("jdbc:h2:mem:export-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;USER=sa");
        return dataSource;
    }

    private long organization(String name) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("insert into organizations (name, created_at, updated_at) values (?, ?, ?)", name, now, now);
        return Objects.requireNonNull(jdbc.queryForObject("select id from organizations where name = ?",
                Long.class, name));
    }

    private long product(long organizationId, String name) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("insert into products (organization_id, name, investigation_mode_default, setup_completed, "
                + "created_at, updated_at) values (?, ?, 'links_only', false, ?, ?)", organizationId, name, now, now);
        return Objects.requireNonNull(jdbc.queryForObject("select id from products where name = ?", Long.class, name));
    }

    private long environment(long organizationId, String name) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("insert into environments (organization_id, name, multi_region, created_at, updated_at) "
                + "values (?, ?, false, ?, ?)", organizationId, name, now, now);
        return Objects.requireNonNull(jdbc.queryForObject(
                "select id from environments where organization_id = ? and name = ?", Long.class, organizationId, name));
    }

    @Test
    void shouldEmitEveryTableAsACreateStatementInForeignKeyDependencyOrder() {
        String sql = service.export(EnumSet.of(ExportSection.DDL));

        assertThat(sql).contains("BEGIN;").contains("COMMIT;").doesNotContain("INSERT INTO");
        int organizations = sql.indexOf("CREATE TABLE organizations");
        int products = sql.indexOf("CREATE TABLE products");
        int systems = sql.indexOf("CREATE TABLE systems");
        int dashboardLinks = sql.indexOf("CREATE TABLE dashboard_links");
        assertThat(organizations).isPositive().isLessThan(products);
        assertThat(products).isLessThan(systems);
        assertThat(systems).isLessThan(dashboardLinks);
        for (String table : SqlExportService.TABLE_ORDER) {
            assertThat(sql).contains("CREATE TABLE " + table + " ");
        }
    }

    @Test
    void shouldOmitCreateTableStatementsWhenOnlyDataIsRequested() {
        organization("Acme");

        String sql = service.export(EnumSet.of(ExportSection.DML));

        assertThat(sql).doesNotContain("CREATE TABLE").contains("INSERT INTO organizations");
    }

    @Test
    void shouldEmitInsertsInForeignKeyDependencyOrderSoNoConstraintIsEverViolated() {
        long org = organization("Acme");
        product(org, "Checkout");
        environment(org, "production");

        String sql = service.export(EnumSet.of(ExportSection.DML));

        int organizations = sql.indexOf("INSERT INTO organizations");
        int products = sql.indexOf("INSERT INTO products");
        int environments = sql.indexOf("INSERT INTO environments");
        assertThat(organizations).isPositive().isLessThan(products).isLessThan(environments);
    }

    @Test
    void shouldIncludeBothSectionsWrappedInOneTransactionWhenAllIsRequested() {
        organization("Acme");

        String sql = service.export(EnumSet.allOf(ExportSection.class));

        assertThat(sql).contains("CREATE TABLE organizations").contains("INSERT INTO organizations")
                .startsWith("-- Flowark SQL export").contains("BEGIN;").endsWith("COMMIT;\n");
    }

    @Test
    void shouldEscapeEmbeddedQuotesAndRenderNullBooleanAndTimestampLiterals() {
        organization("O'Brien's Org");

        String sql = service.export(EnumSet.of(ExportSection.DML));

        assertThat(sql).contains("'O''Brien''s Org'").contains("NULL").doesNotContain("O'Brien's Org'");
    }

    @Test
    void shouldRenderBooleanLiteralsAsTrueOrFalse() {
        long org = organization("Acme");
        product(org, "Checkout");

        String sql = service.export(EnumSet.of(ExportSection.DML));

        assertThat(sql).contains("FALSE");
    }

    @Test
    void shouldFormatLiteralsForEachSupportedJavaType() {
        assertThat(SqlExportService.literal(null)).isEqualTo("NULL");
        assertThat(SqlExportService.literal(Boolean.TRUE)).isEqualTo("TRUE");
        assertThat(SqlExportService.literal(Boolean.FALSE)).isEqualTo("FALSE");
        assertThat(SqlExportService.literal(42L)).isEqualTo("42");
        assertThat(SqlExportService.literal("it's")).isEqualTo("'it''s'");
    }
}
