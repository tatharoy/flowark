package db.migration.sqlite;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;

/**
 * V13 on SQLite: workflows get an entry type and the HTTP method becomes optional (only http entry points have one).
 * SQLite cannot drop NOT NULL, so the table is rebuilt the documented way, as in V10 and V11. Existing workflows become
 * http. The H2 folder does the same with plain SQL.
 */
public class SqliteWorkflowEntryTypeRebuild implements JavaMigration {

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("13");
    }

    @Override
    public String getDescription() {
        return "workflow entry type";
    }

    @Override
    public Integer getChecksum() {
        return 13;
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
        st.execute("CREATE TABLE workflows_new ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "product_id BIGINT NOT NULL, "
                + "name VARCHAR(255) NOT NULL, "
                + "description VARCHAR(2000), "
                + "entry_system_id BIGINT NOT NULL, "
                + "entry_type VARCHAR(30) NOT NULL DEFAULT 'HTTP', "
                + "entry_method VARCHAR(10), "
                + "entry_endpoint VARCHAR(1000) NOT NULL, "
                + "topology TEXT, "
                + "is_favorite BOOLEAN NOT NULL DEFAULT FALSE, "
                + "is_active BOOLEAN NOT NULL DEFAULT TRUE, "
                + "created_at TIMESTAMP NOT NULL, "
                + "updated_at TIMESTAMP NOT NULL, "
                + "attributes TEXT, dashboards TEXT, metadata TEXT, "
                + "CONSTRAINT uq_workflows_product_name UNIQUE (product_id, name), "
                + "CONSTRAINT fk_workflows_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE, "
                + "CONSTRAINT fk_workflows_entry_system FOREIGN KEY (entry_system_id) REFERENCES systems (id))");
        st.execute("INSERT INTO workflows_new (id, product_id, name, description, entry_system_id, entry_type, "
                + "entry_method, entry_endpoint, topology, is_favorite, is_active, created_at, updated_at, attributes, "
                + "dashboards, metadata) "
                + "SELECT id, product_id, name, description, entry_system_id, 'HTTP', entry_method, entry_endpoint, "
                + "topology, is_favorite, is_active, created_at, updated_at, attributes, dashboards, metadata "
                + "FROM workflows");
        st.execute("DROP TABLE workflows");
        st.execute("ALTER TABLE workflows_new RENAME TO workflows");
        st.execute("CREATE INDEX idx_workflows_entry ON workflows (entry_method, entry_endpoint)");
        st.execute("CREATE INDEX idx_workflows_favorite ON workflows (is_favorite)");
    }
}
