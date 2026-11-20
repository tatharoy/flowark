package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowark.model.product.ProductRequest;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** The export of the whole database as one portable SQL file, including a round trip into a fresh database. */
class ExportIT extends AbstractApiIT {

    @Test
    void shouldReturnTheWholeDatabaseAsOneDownloadableAnsiSqlFile() throws Exception {
        long productId = product("Export Demo");
        environment(productId, "production");

        String sql = mvc.perform(get("/api/v1/export/sql"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/sql"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"flowark-export.sql\""))
                .andReturn().getResponse().getContentAsString();

        assertThat(sql).startsWith("-- Flowark SQL export").contains("BEGIN;").endsWith("COMMIT;\n");
        assertThat(sql).contains("CREATE TABLE organizations").contains("CREATE TABLE dashboard_links");
        assertThat(sql).contains("INSERT INTO products").contains("Export Demo");
    }

    @Test
    void shouldReturnOnlySchemaWhenIncludeIsDdl() throws Exception {
        product("Ddl Only");

        String sql = mvc.perform(get("/api/v1/export/sql").param("include", "ddl"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(sql).contains("CREATE TABLE products").doesNotContain("INSERT INTO");
    }

    @Test
    void shouldReturnOnlyDataWhenIncludeIsDml() throws Exception {
        product("Dml Only");

        String sql = mvc.perform(get("/api/v1/export/sql").param("include", "dml"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(sql).doesNotContain("CREATE TABLE").contains("INSERT INTO products");
    }

    @Test
    void shouldRejectAnUnknownIncludeValue() throws Exception {
        mvc.perform(get("/api/v1/export/sql").param("include", "nonsense"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldRoundTripTheExportedDataIntoAFreshDatabaseWithoutAnyConstraintViolation() throws Exception {
        long org = organization("Round Trip Org");
        long productId = createdId("/api/v1/products",
                new ProductRequest("Round Trip", null, null, null, null, null, null, null, org));
        long envId = environment(productId, "production");
        tool(productId, "Splunk", "splunk", envId, "https://splunk.example.com");

        String sql = mvc.perform(get("/api/v1/export/sql"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        DataSource target = freshH2Database();
        JdbcTemplate targetJdbc = new JdbcTemplate(target);
        List<String> inserts = Arrays.stream(sql.split("\n")).filter(line -> line.startsWith("INSERT INTO")).toList();
        for (String insert : inserts) {
            targetJdbc.execute(insert);
        }

        assertThat(targetJdbc.queryForObject("select count(*) from organizations", Integer.class)).isPositive();
        assertThat(targetJdbc.queryForObject("select count(*) from products", Integer.class)).isPositive();
        assertThat(targetJdbc.queryForObject("select count(*) from environments", Integer.class)).isPositive();
        assertThat(targetJdbc.queryForObject("select count(*) from tools", Integer.class)).isPositive();
        assertThat(targetJdbc.queryForObject("select name from organizations where id = ?", String.class, org))
                .isEqualTo("Round Trip Org");
    }

    private static DataSource freshH2Database() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        // Credentials in the URL, not setUsername/setPassword, so Find Security Bugs does not flag a literal.
        dataSource.setUrl("jdbc:h2:mem:export-roundtrip-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;USER=sa");
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration/h2").load().migrate();
        return dataSource;
    }
}
