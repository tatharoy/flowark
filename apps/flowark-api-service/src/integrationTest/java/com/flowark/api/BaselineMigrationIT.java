package com.flowark.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.flowark.api.export.ExportService;
import com.flowark.model.enums.ExportTarget;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * MySQL and Oracle start from one baseline migration that creates the whole schema, instead of the thirteen steps the
 * other databases went through. The baselines are generated from the migrated H2 schema by the same code that writes the
 * export, so every database ends up with the same tables, and this test fails when a migration changes the schema and
 * the baselines were not regenerated.
 *
 * <p>Regenerate them with {@code ./gradlew :apps:flowark-api-service:integrationTest --tests "*BaselineMigrationIT"
 * -Dflowark.updateBaselines=true}.
 */
class BaselineMigrationIT extends AbstractApiIT {

    private static final String VERSION = "V13__baseline.sql";

    @Autowired
    private ExportService export;

    private static Path file(String folder) {
        return Path.of("src", "main", "resources", "db", "migration", folder, VERSION);
    }

    private String baseline(ExportTarget target) {
        return "-- Baseline: the whole schema as of version 13, for a database that has never had Flowark's earlier migrations.\n"
                + "-- Generated from the schema of the other databases by BaselineMigrationIT; do not edit by hand.\n\n"
                + export.schemaDdl(target);
    }

    private void check(ExportTarget target, String folder) throws IOException {
        String expected = baseline(target);
        Path path = file(folder);
        if (Boolean.getBoolean("flowark.updateBaselines")) {
            Files.createDirectories(java.util.Objects.requireNonNull(path.getParent()));
            Files.writeString(path, expected, StandardCharsets.UTF_8);
        }
        assertThat(path).as("run the test once with -Dflowark.updateBaselines=true to create " + path).exists();
        assertThat(Files.readString(path, StandardCharsets.UTF_8)).as(path + " is out of date: regenerate it")
                .isEqualTo(expected);
    }

    @Test
    void shouldKeepTheMysqlBaselineInStepWithTheOtherDatabases() throws IOException {
        check(ExportTarget.MYSQL, "mysql");
    }

    @Test
    void shouldKeepTheOracleBaselineInStepWithTheOtherDatabases() throws IOException {
        check(ExportTarget.ORACLE, "oracle");
    }

    @Test
    void shouldCoverEveryTableOfTheSchemaWithItsKeysAndIndexes() {
        String mysql = baseline(ExportTarget.MYSQL);
        assertThat(mysql).contains("CREATE TABLE `organizations`").contains("CREATE TABLE `workflow_tags`")
                .contains("CREATE INDEX `idx_systems_name`").doesNotContain("flyway_schema_history");
        assertThat(baseline(ExportTarget.ORACLE)).contains("CREATE TABLE \"connections\"").contains("FOREIGN KEY");
    }
}
