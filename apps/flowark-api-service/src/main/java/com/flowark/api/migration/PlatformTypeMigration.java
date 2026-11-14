package com.flowark.api.migration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;

/**
 * V12: platform types say what kind of platform it is instead of naming a vendor product. Each version 1 value is
 * rewritten to its kind ({@code eks} becomes {@code kubernetes}) and kept in {@code metadata.technology} unless the
 * platform already has one, so nothing is lost. The mapping is frozen here on purpose: a migration must not change
 * when the model's enum does. Plain JDBC, shared by H2 and SQLite through two thin subclasses.
 */
public abstract class PlatformTypeMigration implements JavaMigration {

    static final Map<String, String> TYPES = Map.of(
            "aks", "kubernetes", "eks", "kubernetes", "gke", "kubernetes",
            "lambda", "serverless", "function", "serverless",
            "ecs", "container_service",
            "linux", "virtual_machine",
            "weblogic", "application_server", "tomcat", "application_server",
            "kafka", "event_streaming");

    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() { };

    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("12");
    }

    @Override
    public String getDescription() {
        return "platform types by kind";
    }

    @Override
    public Integer getChecksum() {
        return 12;
    }

    @Override
    public boolean canExecuteInTransaction() {
        return true;
    }

    private record Row(long id, String type, String metadata) {
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        List<Row> rows = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("select id, type, metadata from platforms "
                + "where type is not null");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new Row(rs.getLong(1), rs.getString(2), rs.getString(3)));
            }
        }
        try (PreparedStatement update = connection.prepareStatement(
                "update platforms set type = ?, metadata = ? where id = ?")) {
            for (Row row : rows) {
                String old = row.type().trim().toLowerCase(Locale.ROOT);
                String kind = TYPES.get(old);
                if (kind == null) {
                    continue;
                }
                Map<String, Object> metadata = row.metadata() == null || row.metadata().isBlank()
                        ? new LinkedHashMap<>() : mapper.readValue(row.metadata(), MAP);
                metadata.putIfAbsent("technology", old);
                update.setString(1, kind);
                update.setString(2, mapper.writeValueAsString(metadata));
                update.setLong(3, row.id());
                update.addBatch();
            }
            update.executeBatch();
        }
    }
}
