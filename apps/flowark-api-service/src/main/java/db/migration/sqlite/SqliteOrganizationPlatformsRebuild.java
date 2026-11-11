package db.migration.sqlite;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;

/**
 * V11 on SQLite: platforms belong to an organization (optionally private to one product) and products choose the shared
 * ones through product_platforms. SQLite cannot drop the product_id foreign key, so the table is rebuilt the documented
 * way, as in V10. The H2 folder does the same with plain SQL.
 */
public class SqliteOrganizationPlatformsRebuild implements JavaMigration {

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("11");
    }

    @Override
    public String getDescription() {
        return "organization platforms";
    }

    @Override
    public Integer getChecksum() {
        return 11;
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
        st.execute("CREATE TABLE platforms_new ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "organization_id BIGINT NOT NULL REFERENCES organizations (id), "
                + "owner_product_id BIGINT REFERENCES products (id) ON DELETE CASCADE, "
                + "name VARCHAR(255) NOT NULL, description VARCHAR(2000), deployment_model VARCHAR(20) NOT NULL, "
                + "provider VARCHAR(20), type VARCHAR(30), locations TEXT, environments TEXT, attributes TEXT, "
                + "dashboards TEXT, metadata TEXT, created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, "
                + "CONSTRAINT uq_platforms_organization_name UNIQUE (organization_id, name))");
        st.execute("INSERT INTO platforms_new (id, organization_id, owner_product_id, name, description, "
                + "deployment_model, provider, type, locations, environments, attributes, dashboards, metadata, "
                + "created_at, updated_at) SELECT p.id, pr.organization_id, p.product_id, p.name, p.description, "
                + "p.deployment_model, p.provider, p.type, p.locations, p.environments, p.attributes, p.dashboards, "
                + "p.metadata, p.created_at, p.updated_at FROM platforms p JOIN products pr ON pr.id = p.product_id");
        st.execute("DROP TABLE platforms");
        st.execute("ALTER TABLE platforms_new RENAME TO platforms");
        st.execute("CREATE INDEX idx_platforms_owner ON platforms (owner_product_id)");
        st.execute("CREATE TABLE product_platforms ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, product_id BIGINT NOT NULL, platform_id BIGINT NOT NULL, "
                + "attributes TEXT, created_at TIMESTAMP NOT NULL, updated_at TIMESTAMP NOT NULL, "
                + "CONSTRAINT uq_product_platforms UNIQUE (product_id, platform_id), "
                + "CONSTRAINT fk_product_platforms_product FOREIGN KEY (product_id) REFERENCES products (id) "
                + "ON DELETE CASCADE, "
                + "CONSTRAINT fk_product_platforms_platform FOREIGN KEY (platform_id) REFERENCES platforms (id))");
        st.execute("CREATE INDEX idx_product_platforms_platform ON product_platforms (platform_id)");
    }
}
