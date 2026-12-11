package com.societix.filestorage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Database-enforced tenant isolation and policy constraints of the {@code files} table
 * (task 34.4; V24; Req 1.11, 1.12, 17.7). Observations run as a non-superuser, NOBYPASSRLS role
 * (a superuser would silently bypass RLS). Skipped where Docker is unavailable; runs in CI.
 */
@Tag("testcontainers")
@Testcontainers(disabledWithoutDocker = true)
class FilesRlsIT {

    private static final String APP_ROLE = "societix_app";
    private static final String APP_PW = "societix_app_pw";
    private static final String GUC = "app.current_society";

    @Container
    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withDatabaseName("societix_files_rls_test")
                    .withUsername("societix_owner")
                    .withPassword("societix_owner");

    private static UUID societyA;
    private static UUID societyB;
    private static UUID userA;
    private static UUID fileA;

    private static DataSource ownerDs() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        return ds;
    }

    private static DataSource appDs() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(APP_ROLE);
        ds.setPassword(APP_PW);
        return ds;
    }

    @BeforeAll
    static void migrateAndSeed() throws SQLException {
        Flyway.configure().dataSource(ownerDs()).locations("classpath:db/migration").load().migrate();
        try (Connection owner = ownerDs().getConnection()) {
            try (Statement st = owner.createStatement()) {
                st.execute("CREATE ROLE " + APP_ROLE + " LOGIN PASSWORD '" + APP_PW
                        + "' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE");
                st.execute("GRANT USAGE ON SCHEMA public TO " + APP_ROLE);
                st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON files TO " + APP_ROLE);
            }
            societyA = insert(owner, "INSERT INTO societies (name) VALUES ('A') RETURNING id");
            societyB = insert(owner, "INSERT INTO societies (name) VALUES ('B') RETURNING id");
            userA = insert(owner, "INSERT INTO users (email, full_name) VALUES ('f@example.com', 'f') RETURNING id");
            fileA = insertFile(owner, societyA, "A/key-1", "image/png", 10);
            insertFile(owner, societyB, "B/key-1", "application/pdf", 10);
        }
    }

    @Test
    void readsAndWritesAreConfinedToTheCurrentSociety() throws SQLException {
        try (Connection app = appDs().getConnection()) {
            app.setAutoCommit(false);
            setGuc(app, societyB);
            assertThat(count(app, "SELECT count(*) FROM files")).isEqualTo(1);
            assertThat(count(app, "SELECT count(*) FROM files WHERE id = '" + fileA + "'")).isZero();
            try (PreparedStatement del = app.prepareStatement("DELETE FROM files WHERE id = ?")) {
                del.setObject(1, fileA);
                assertThat(del.executeUpdate()).isZero();
            }
            app.rollback();
        }
    }

    @Test
    void unsetContextSeesNoFiles() throws SQLException {
        try (Connection app = appDs().getConnection()) {
            app.setAutoCommit(false);
            assertThat(count(app, "SELECT count(*) FROM files")).isZero();
            app.rollback();
        }
    }

    @Test
    void insertIntoAnotherSocietyIsRejected() throws SQLException {
        try (Connection app = appDs().getConnection()) {
            app.setAutoCommit(false);
            setGuc(app, societyB);
            assertThatThrownBy(() -> insertFile(app, societyA, "A/key-2", "image/png", 10))
                    .isInstanceOf(SQLException.class);
            app.rollback();
        }
    }

    @Test
    void outOfPolicyRowsCannotExistEvenIfTheServiceIsBypassed() throws SQLException {
        try (Connection app = appDs().getConnection()) {
            app.setAutoCommit(false);
            setGuc(app, societyA);
            assertThatThrownBy(() -> insertFile(app, societyA, "A/bad-type", "text/html", 10))
                    .isInstanceOf(SQLException.class);
            app.rollback();
        }
        try (Connection app = appDs().getConnection()) {
            app.setAutoCommit(false);
            setGuc(app, societyA);
            assertThatThrownBy(() -> insertFile(app, societyA, "A/too-big", "image/png", 10_485_761L))
                    .isInstanceOf(SQLException.class);
            app.rollback();
        }
    }

    private static UUID insert(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            return rs.getObject(1, UUID.class);
        }
    }

    /** Inserts a files row on the given connection; binds the GUC first when the connection has none. */
    private static UUID insertFile(Connection c, UUID society, String key, String type, long size)
            throws SQLException {
        boolean auto = c.getAutoCommit();
        if (auto) {
            c.setAutoCommit(false);
            setGuc(c, society);
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO files (society_id, original_name, content_type, size_bytes, storage_key, "
                        + "uploaded_by_user_id) VALUES (?, 'f', ?, ?, ?, ?) RETURNING id")) {
            ps.setObject(1, society);
            ps.setString(2, type);
            ps.setLong(3, size);
            ps.setString(4, key);
            ps.setObject(5, userA);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                UUID id = rs.getObject(1, UUID.class);
                if (auto) {
                    c.commit();
                }
                return id;
            }
        } finally {
            if (auto) {
                c.setAutoCommit(true);
            }
        }
    }

    private static void setGuc(Connection c, UUID society) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT set_config(?, ?, true)")) {
            ps.setString(1, GUC);
            ps.setString(2, society.toString());
            ps.execute();
        }
    }

    private static int count(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
