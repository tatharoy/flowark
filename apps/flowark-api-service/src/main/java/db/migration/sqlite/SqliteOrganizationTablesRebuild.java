package db.migration.sqlite;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;

/**
 * V10 on SQLite: drops product_id from environments and tools. SQLite cannot drop a foreign-key column, so the tables
 * are rebuilt the documented way (foreign keys off, create the new table, copy, drop the old one, rename). The pragma
 * cannot change inside a transaction, so this migration manages its own transaction and checks every foreign key
 * before it commits. The H2 folder does the same with ALTER TABLE statements.
 */
public class SqliteOrganizationTablesRebuild implements JavaMigration {

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("10");
    }

    @Override
    public String getDescription() {
        return "drop product from environments and tools";
    }

    @Override
    public Integer getChecksum() {
        return 10;
    }

    @Override
    public boolean canExecuteInTransaction() {
        return false;
    }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean autoCommit = connection.getAutoCommit();
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA foreign_keys = OFF");
            connection.setAutoCommit(false);
            try {
                rebuild(st);
                try (ResultSet broken = st.executeQuery("PRAGMA foreign_key_check")) {
                    if (broken.next()) {
                        throw new SQLException("Foreign key check failed on table " + broken.getString(1));
                    }
                }
                connection.commit();
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(autoCommit);
                st.execute("PRAGMA foreign_keys = ON");
            }
        }
    }

    private static void rebuild(Statement st) throws SQLException {
        st.execute("CREATE TABLE environments_new ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "organization_id BIGINT NOT NULL REFERENCES organizations (id), "
                + "name VARCHAR(100) NOT NULL, label VARCHAR(255), "
                + "multi_region BOOLEAN NOT NULL DEFAULT FALSE, attributes TEXT, metadata TEXT, "
                + "created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, "
                + "CONSTRAINT uq_environments_organization_name UNIQUE (organization_id, name))");
        st.execute("INSERT INTO environments_new (id, organization_id, name, label, multi_region, attributes, metadata, "
                + "created_at, updated_at) SELECT id, organization_id, name, label, multi_region, attributes, metadata, "
                + "created_at, updated_at FROM environments");
        st.execute("CREATE TABLE tools_new ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "organization_id BIGINT NOT NULL REFERENCES organizations (id), "
                + "name VARCHAR(100) NOT NULL, category VARCHAR(50) NOT NULL, vendor VARCHAR(50) NOT NULL, "
                + "icon VARCHAR(100), search_url_template VARCHAR(2000), variables TEXT, attributes TEXT, "
                + "metadata TEXT, base_url VARCHAR(1000), links TEXT, "
                + "created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, "
                + "CONSTRAINT uq_tools_organization_name UNIQUE (organization_id, name))");
        st.execute("INSERT INTO tools_new (id, organization_id, name, category, vendor, icon, search_url_template, "
                + "variables, attributes, metadata, base_url, links, created_at, updated_at) "
                + "SELECT id, organization_id, name, category, vendor, icon, search_url_template, variables, "
                + "attributes, metadata, base_url, links, created_at, updated_at FROM tools");
        st.execute("CREATE TABLE tool_environments_new ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, tool_id BIGINT NOT NULL, environment_id BIGINT NOT NULL, "
                + "base_url VARCHAR(1000) NOT NULL, "
                + "CONSTRAINT uq_tool_environments UNIQUE (tool_id, environment_id), "
                + "CONSTRAINT fk_tool_environments_tool FOREIGN KEY (tool_id) REFERENCES tools (id) ON DELETE CASCADE, "
                + "CONSTRAINT fk_tool_environments_env FOREIGN KEY (environment_id) REFERENCES environments (id) "
                + "ON DELETE CASCADE)");
        st.execute("INSERT INTO tool_environments_new (id, tool_id, environment_id, base_url) "
                + "SELECT id, tool_id, environment_id, base_url FROM tool_environments");
        st.execute("DROP TABLE tool_environments");
        st.execute("DROP TABLE tools");
        st.execute("DROP TABLE environments");
        st.execute("ALTER TABLE environments_new RENAME TO environments");
        st.execute("ALTER TABLE tools_new RENAME TO tools");
        st.execute("ALTER TABLE tool_environments_new RENAME TO tool_environments");
    }
}
