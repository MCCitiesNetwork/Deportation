package com.minecraftcitiesnetwork.deportation.data.maria;

import com.minecraftcitiesnetwork.deportation.config.DatabaseSettings;
import com.minecraftcitiesnetwork.deportation.data.DeportationRepository;
import org.jetbrains.annotations.NotNull;
import org.testcontainers.mariadb.MariaDBContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * One real MariaDB for the whole test run. Needs a running Docker daemon, and fails without one.
 *
 * <p>Each test class works in a database of its own, so a migration test can start from an empty or
 * a pre-2.0 schema without disturbing anybody else.
 */
public abstract class AbstractDatabaseTest {

    /** The only one that may create a database per test class. */
    private static final String USERNAME = "root";

    @SuppressWarnings("resource")
    private static final MariaDBContainer CONTAINER = new MariaDBContainer(System.getProperty("mariadb.image"))
            .withUsername(USERNAME)
            .withPassword("rootpass");

    static {
        CONTAINER.start();
    }

    protected static @NotNull Logger logger() {
        return Logger.getLogger("deportation-test");
    }

    /** Drops and recreates {@code schema}, leaving it empty. */
    protected static void recreateSchema(@NotNull String schema) throws SQLException {
        execute("mysql", "DROP DATABASE IF EXISTS " + schema, "CREATE DATABASE " + schema);
    }

    protected static @NotNull DatabaseSettings settings(@NotNull String schema) {
        return new DatabaseSettings(CONTAINER.getHost(), CONTAINER.getFirstMappedPort(), schema,
                CONTAINER.getUsername(), CONTAINER.getPassword(), "?sslMode=disable");
    }

    /** @return a repository of its own pool, for the caller to close */
    protected static @NotNull DeportationRepository repository(@NotNull String schema) {
        return new DeportationRepository(new MariaDatabase(settings(schema), logger()), logger());
    }

    protected static @NotNull Connection connect(@NotNull String schema) throws SQLException {
        DatabaseSettings settings = settings(schema);
        return DriverManager.getConnection(settings.jdbcUrl(), settings.username(), settings.password());
    }

    protected static void execute(@NotNull String schema, @NotNull String... statements)
            throws SQLException {
        try (Connection connection = connect(schema);
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
        }
    }

    /** Every value of the first column, as text. {@code null} stays {@code null}. */
    protected static @NotNull List<String> column(@NotNull String schema, @NotNull String sql)
            throws SQLException {
        List<String> values = new ArrayList<>();
        try (Connection connection = connect(schema);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                values.add(rows.getString(1));
            }
        }
        return values;
    }
}
