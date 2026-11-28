package com.flowark.api.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.flowark.api.export.TableDef.ColumnDef;
import com.flowark.api.export.TableDef.ColumnDef.Kind;
import com.flowark.api.export.TableDef.DeleteRule;
import com.flowark.api.export.TableDef.ForeignKeyDef;
import com.flowark.api.export.TableDef.IndexDef;
import com.flowark.model.enums.ExportTarget;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlDialectTest {

    private static final SqlDialect PG = SqlDialect.of(ExportTarget.POSTGRESQL);
    private static final SqlDialect MYSQL = SqlDialect.of(ExportTarget.MYSQL);
    private static final SqlDialect ORACLE = SqlDialect.of(ExportTarget.ORACLE);

    private static ColumnDef col(String name, Kind kind, int size) {
        return new ColumnDef(name, name, kind, size, 0, true, false);
    }

    private static ColumnDef id() {
        return new ColumnDef("id", "ID", Kind.BIGINT, 19, 0, false, true);
    }

    // ---- values ---------------------------------------------------------------------------------------------------

    @Test
    void shouldWriteNullAndNumbersAndBooleansForEveryDialect() {
        ColumnDef number = col("n", Kind.INTEGER, 10);
        ColumnDef flag = col("f", Kind.BOOLEAN, 1);
        for (SqlDialect dialect : List.of(PG, MYSQL, ORACLE)) {
            assertThat(dialect.literal(number, null)).isEqualTo("NULL");
            assertThat(dialect.literal(number, 42)).isEqualTo("42");
            assertThat(dialect.literal(col("d", Kind.DECIMAL, 10), new BigDecimal("1E+3"))).isEqualTo("1000");
        }
        assertThat(PG.literal(flag, true)).isEqualTo("TRUE");
        assertThat(PG.literal(flag, 0)).isEqualTo("FALSE");
        assertThat(MYSQL.literal(flag, Boolean.TRUE)).isEqualTo("1");
        assertThat(MYSQL.literal(flag, "false")).isEqualTo("0");
        assertThat(ORACLE.literal(flag, 1)).isEqualTo("1");
        assertThat(ORACLE.literal(flag, "t")).isEqualTo("1");
    }

    @Test
    void shouldWriteTimestampsAsTheWallClockTimeFlowarkStoredInTheDialectsForm() {
        ColumnDef at = col("t", Kind.TIMESTAMP, 6);
        LocalDateTime time = LocalDateTime.of(2026, 11, 28, 9, 12, 3, 123_456_000);
        assertThat(PG.literal(at, Timestamp.valueOf(time))).isEqualTo("'2026-11-28 09:12:03.123456'");
        assertThat(MYSQL.literal(at, time)).isEqualTo("'2026-11-28 09:12:03.123456'");
        assertThat(ORACLE.literal(at, time)).isEqualTo("TIMESTAMP '2026-11-28 09:12:03.123456'");
        assertThat(SqlDialect.timestampText(LocalDateTime.of(2026, 1, 2, 3, 4))).isEqualTo("2026-01-02 03:04:00.000000");
        assertThat(SqlDialect.timestampText(OffsetDateTime.of(time, ZoneOffset.ofHours(2))))
                .isEqualTo("2026-11-28 07:12:03.123456");
        assertThat(SqlDialect.timestampText(Instant.parse("2026-11-28T09:12:03Z"))).isEqualTo("2026-11-28 09:12:03.000000");
        assertThat(SqlDialect.timestampText("2026-11-28T09:12:03Z")).isEqualTo("2026-11-28 09:12:03");
    }

    @Test
    void shouldEscapeTextForEachDialect() {
        ColumnDef text = col("s", Kind.VARCHAR, 100);
        String tricky = "it's a \\ path; \"q\"\nline2";
        assertThat(PG.literal(text, tricky)).isEqualTo("'it''s a \\ path; \"q\"\nline2'");
        assertThat(MYSQL.literal(text, tricky)).isEqualTo("'it\\'s a \\\\ path; \"q\"\nline2'");
        assertThat(ORACLE.literal(text, tricky)).isEqualTo("'it''s a \\ path; \"q\"' ||\n  CHR(10) ||\n  'line2'");
        assertThat(PG.literal(text, "a\u0000b")).isEqualTo("'ab'");
        assertThat(MYSQL.literal(text, "a\u0000b")).isEqualTo("'a\\0b'");
    }

    @Test
    void shouldWriteAnEmptyStringAsNullForOracleBecauseOracleStoresItThatWay() {
        assertThat(ORACLE.literal(col("s", Kind.VARCHAR, 10), "")).isEqualTo("NULL");
        assertThat(PG.literal(col("s", Kind.VARCHAR, 10), "")).isEqualTo("''");
    }

    @Test
    void shouldNeverPutARawNewlineInsideAnOracleLiteralBecauseSqlPlusEndsAStatementAtASemicolonLine() {
        String awkward = "ends with a semicolon;\n/\n-- looks like a comment\n/* and a block */\n\nblank above\r\nwindows";
        String literal = ORACLE.literal(col("m", Kind.TEXT, 0), awkward);
        // every line of the literal is a whole quoted piece, a CHR(...) call or a || joint: none is text from the value
        assertThat(literal.lines()).allSatisfy(line -> assertThat(line.trim())
                .matches("(TO_CLOB\\('([^']|'')*'\\)|CHR\\((10|13)\\))( \\|\\|)?"));
        assertThat(literal).contains("CHR(10)").contains("CHR(13)").doesNotContain("\nblank").doesNotContain("\n/\n");
        assertThat(ORACLE.literal(col("v", Kind.VARCHAR, 100), "a\nb")).isEqualTo("'a' ||\n  CHR(10) ||\n  'b'");
        assertThat(ORACLE.literal(col("v", Kind.VARCHAR, 100), "\n")).isEqualTo("CHR(10)");
    }

    @Test
    void shouldCutLongTextIntoLinesForOracleAndBuildClobsWithToClob() {
        String longText = "é".repeat(4000) + "x'y";
        String clob = ORACLE.literal(col("m", Kind.TEXT, 0), longText);
        assertThat(clob).startsWith("TO_CLOB('").contains(" ||\n  TO_CLOB('");
        assertThat(clob.lines()).allSatisfy(line -> assertThat(line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)
                .isLessThan(2000));
        assertThat(clob.replaceAll("'\\) \\|\\|\\n  TO_CLOB\\('", "").replace("TO_CLOB('", "").replace("')", "").replace("''",
                "'"))
                .isEqualTo(longText);

        String varchar = ORACLE.literal(col("v", Kind.VARCHAR, 3000), "a".repeat(3000));
        assertThat(varchar).doesNotContain("TO_CLOB").contains("' ||\n  '");
    }

    // ---- DDL --------------------------------------------------------------------------------------------------------

    private static TableDef table(String name, List<ColumnDef> columns, List<ForeignKeyDef> keys, List<IndexDef> indexes) {
        return new TableDef(name, name, columns, List.of("id"), List.of(List.of("name")), keys, indexes);
    }

    @Test
    void shouldCreateTablesWithTheDialectsTypesAndGeneratedIds() {
        TableDef organizations = table("organizations",
                List.of(id(), col("name", Kind.VARCHAR, 255), col("metadata", Kind.TEXT, 0), col("created_at", Kind.TIMESTAMP, 6),
                        col("active", Kind.BOOLEAN, 1)), List.of(), List.of());
        String pg = PG.createTable(organizations, List.of(), new ArrayList<>());
        assertThat(pg).contains("CREATE TABLE \"organizations\"")
                .contains("\"id\" BIGINT GENERATED BY DEFAULT AS IDENTITY NOT NULL")
                .contains("\"name\" VARCHAR(255)").contains("\"metadata\" TEXT").contains("\"created_at\" TIMESTAMP")
                .contains("\"active\" BOOLEAN").contains("PRIMARY KEY (\"id\")").contains("UNIQUE (\"name\")");

        String mysql = MYSQL.createTable(organizations, List.of(), new ArrayList<>());
        assertThat(mysql).contains("CREATE TABLE `organizations`").contains("`id` BIGINT NOT NULL AUTO_INCREMENT")
                .contains("`metadata` LONGTEXT").contains("`created_at` DATETIME(6)").contains("`active` TINYINT(1)")
                .endsWith("ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;");

        String oracle = ORACLE.createTable(organizations, List.of(), new ArrayList<>());
        assertThat(oracle).contains("\"id\" NUMBER(19) GENERATED BY DEFAULT AS IDENTITY NOT NULL")
                .contains("\"name\" VARCHAR2(255 CHAR)").contains("\"metadata\" CLOB").contains("\"created_at\" TIMESTAMP(6)")
                .contains("\"active\" NUMBER(1)");
    }

    @Test
    void shouldAddAForeignKeyAfterwardsWhenItsTableIsNotCreatedYet() {
        ForeignKeyDef key = new ForeignKeyDef(List.of("organization_id"), "organizations", List.of("id"), DeleteRule.CASCADE);
        TableDef products = table("products", List.of(id(), col("name", Kind.VARCHAR, 255), col("organization_id", Kind.BIGINT,
                19)),
                List.of(key), List.of());

        List<String> deferred = new ArrayList<>();
        assertThat(PG.createTable(products, List.of("organizations"), deferred))
                .contains("FOREIGN KEY (\"organization_id\") REFERENCES \"organizations\" (\"id\") ON DELETE CASCADE");
        assertThat(deferred).isEmpty();

        assertThat(PG.createTable(products, List.of(), deferred)).doesNotContain("FOREIGN KEY");
        assertThat(deferred).singleElement().asString().startsWith("ALTER TABLE \"products\" ADD FOREIGN KEY");
    }

    @Test
    void shouldCutALongTextColumnInAnIndexForMysqlOnlyWhenTheKeyIsTooLong() {
        TableDef workflows = table("workflows", List.of(id(), col("name", Kind.VARCHAR, 255), col("entry_method", Kind.VARCHAR,
                10),
                col("entry_endpoint", Kind.VARCHAR, 1000)), List.of(), List.of());
        IndexDef long4k = new IndexDef("idx_workflows_entry", List.of("entry_method", "entry_endpoint"));
        assertThat(MYSQL.createIndex(workflows, long4k)).contains("`entry_endpoint`(191)").contains("`entry_method`,");
        assertThat(PG.createIndex(workflows, long4k)).contains("(\"entry_method\", \"entry_endpoint\")").doesNotContain("(191)");
        assertThat(MYSQL.createIndex(workflows, new IndexDef("idx_workflows_name", List.of("name")))).doesNotContain("(191)");
    }

    @Test
    void shouldMoveTheIdCounterInTheDialectsForm() {
        TableDef organizations = table("organizations", List.of(id(), col("name", Kind.VARCHAR, 255)), List.of(), List.of());
        assertThat(PG.resetCounter(organizations, id(), 18))
                .isEqualTo("ALTER TABLE \"organizations\" ALTER COLUMN \"id\" RESTART WITH 18;");
        assertThat(MYSQL.resetCounter(organizations, id(), 18)).isEqualTo("ALTER TABLE `organizations` AUTO_INCREMENT = 18;");
        assertThat(ORACLE.resetCounter(organizations, id(), 18)).contains("START WITH LIMIT VALUE");
    }

    @Test
    void shouldKeepDdlAndCountersInTheTransactionOnlyWhereTheDatabaseAllowsIt() {
        assertThat(PG.ddlInsideTransaction()).isTrue();
        assertThat(PG.counterResetInsideTransaction()).isTrue();
        assertThat(MYSQL.ddlInsideTransaction()).isFalse();
        assertThat(MYSQL.counterResetInsideTransaction()).isFalse();
        assertThat(ORACLE.ddlInsideTransaction()).isFalse();
        assertThat(ORACLE.prologue()).contains("SET DEFINE OFF", "SET SQLBLANKLINES ON");
    }

    // ---- reading the source -------------------------------------------------------------------------------------------

    @Test
    void shouldMapJdbcTypesToTheKindsTheDialectsKnow() {
        assertThat(SchemaReader.kindOf(Types.BIGINT, 19, "BIGINT")).isEqualTo(Kind.BIGINT);
        assertThat(SchemaReader.kindOf(Types.INTEGER, 10, "INT")).isEqualTo(Kind.INTEGER);
        assertThat(SchemaReader.kindOf(Types.BIT, 1, "bool")).isEqualTo(Kind.BOOLEAN);
        assertThat(SchemaReader.kindOf(Types.BOOLEAN, 1, "BOOLEAN")).isEqualTo(Kind.BOOLEAN);
        assertThat(SchemaReader.kindOf(Types.TIMESTAMP, 26, "TIMESTAMP")).isEqualTo(Kind.TIMESTAMP);
        assertThat(SchemaReader.kindOf(Types.VARCHAR, 255, "VARCHAR")).isEqualTo(Kind.VARCHAR);
        assertThat(SchemaReader.kindOf(Types.VARCHAR, Integer.MAX_VALUE, "text")).isEqualTo(Kind.TEXT);
        assertThat(SchemaReader.kindOf(Types.CLOB, 0, "CLOB")).isEqualTo(Kind.TEXT);
        assertThat(SchemaReader.kindOf(Types.DECIMAL, 10, "DECIMAL")).isEqualTo(Kind.DECIMAL);
        assertThatThrownBy(() -> SchemaReader.kindOf(Types.BLOB, 0, "BLOB")).hasMessageContaining("Cannot export");
    }

    @Test
    void shouldTakeCredentialsOutOfAJdbcAddress() {
        assertThat(ExportService.withoutCredentials("jdbc:h2:mem:flowark;DB_CLOSE_DELAY=-1;USER=sa;PASSWORD=x"))
                .isEqualTo("jdbc:h2:mem:flowark;DB_CLOSE_DELAY=-1");
        assertThat(ExportService
                .withoutCredentials("jdbc:postgresql://flowark:secret@db:5432/flowark?user=a&password=b&ssl=true"))
                .isEqualTo("jdbc:postgresql://db:5432/flowark?ssl=true");
        assertThat(ExportService.withoutCredentials("jdbc:sqlite:./flowark.db?foreign_keys=on"))
                .isEqualTo("jdbc:sqlite:./flowark.db?foreign_keys=on");
    }

    @Test
    void shouldDescribeTheFlywayHistoryTableTheWayFlywayCreatesIt() {
        TableDef history = ExportService.historyTable();
        assertThat(history.name()).isEqualTo("flyway_schema_history");
        assertThat(history.primaryKey()).containsExactly("installed_rank");
        assertThat(history.columns()).extracting(ColumnDef::name).containsExactly("installed_rank", "version", "description",
                "type", "script", "checksum", "installed_by", "installed_on", "execution_time", "success");
        assertThat(history.indexes()).singleElement().extracting(IndexDef::name).isEqualTo("flyway_schema_history_s_idx");
    }
}
