package com.minecraftcitiesnetwork.deportation.data.maria;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;
import javax.sql.DataSource;

/**
 * Brings the schema up to the version this build needs.
 *
 * <p>A schema newer than this build is refused rather than written to. The version table carries the plugin's
 * name, because plugins that share a database would otherwise read each other's version.
 *
 * <p>MariaDB commits every DDL statement by itself, so a crash can leave a migration applied but not recorded.
 * Each migration file must therefore be safe to run again.
 */
public final class MariaSchemaMigrator {

    /** On the classpath, so always with forward slashes. */
    private static final String MIGRATION_DIRECTORY = "sql/migrations/";

    private static final String BOOTSTRAP_DDL = """
            CREATE TABLE IF NOT EXISTS deportation_schema_version
            (
                version     INT          NOT NULL PRIMARY KEY,
                description VARCHAR(255) NOT NULL,
                applied_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
            )
            """;

    private static final String SELECT_VERSION =
            "SELECT COALESCE(MAX(version), 0) FROM deportation_schema_version";

    private static final String INSERT_VERSION =
            "INSERT INTO deportation_schema_version (version, description) VALUES (?, ?)";

    private static final List<MigrationStep> DEFAULT_MIGRATIONS = List.of(
            new MigrationStep(1, "initial schema", "V1__initial_schema.sql"),
            new MigrationStep(2, "nullability and player name", "V2__nullability_and_player_name.sql"),
            new MigrationStep(3, "drop online column", "V3__drop_online.sql"),
            new MigrationStep(4, "deportation history", "V4__history.sql"),
            new MigrationStep(5, "deportation group", "V5__deportation_group.sql")
    );

    private MariaSchemaMigrator() {
    }

    /** @param resourcePath file name inside the migration directory */
    public record MigrationStep(int version, @NotNull String description,
                                @NotNull String resourcePath) {
        public MigrationStep {
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(resourcePath, "resourcePath");
        }
    }

    /**
     * @return the migrations this build ships, in ascending version order
     */
    public static @NotNull List<MigrationStep> defaultMigrations() {
        return DEFAULT_MIGRATIONS;
    }

    /**
     * Applies every migration newer than the recorded schema version.
     *
     * @param steps ascending by version
     * @throws SQLException on any failure, or when the recorded version is newer than the last step
     */
    public static void migrate(@NotNull DataSource dataSource, @NotNull List<MigrationStep> steps,
                               @NotNull Logger logger) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(BOOTSTRAP_DDL);
                }
                connection.commit();

                int currentVersion = readVersion(connection);
                int latestVersion = steps.getLast().version();
                if (currentVersion > latestVersion) {
                    throw new SQLException("Database schema version " + currentVersion
                            + " is newer than the maximum supported version " + latestVersion
                            + ". Please update the plugin.");
                }
                for (MigrationStep step : steps) {
                    if (step.version() > currentVersion) {
                        applyStep(connection, step);
                        logger.info("Applied migration V" + step.version() + ": " + step.description());
                    }
                }
            } catch (SQLException | RuntimeException ex) {
                rollbackQuietly(connection, logger);
                throw ex;
            }
        }
    }

    private static int readVersion(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(SELECT_VERSION)) {
            resultSet.next();
            return resultSet.getInt(1);
        }
    }

    private static void applyStep(@NotNull Connection connection, @NotNull MigrationStep step) throws SQLException {
        List<String> statements = splitStatements(loadResource(MIGRATION_DIRECTORY + step.resourcePath()));
        if (statements.isEmpty()) {
            throw new SQLException("Migration V" + step.version() + " ("
                    + step.resourcePath() + ") contains no statements");
        }
        try (Statement statement = connection.createStatement()) {
            for (String single : statements) {
                statement.execute(single);
            }
        }
        try (PreparedStatement insert = connection.prepareStatement(INSERT_VERSION)) {
            insert.setInt(1, step.version());
            insert.setString(2, step.description());
            insert.executeUpdate();
        }
        connection.commit();
    }

    private static void rollbackQuietly(@NotNull Connection connection, @NotNull Logger logger) {
        try {
            connection.rollback();
        } catch (SQLException ex) {
            logger.severe("Failed to roll back a failed migration: " + ex.getMessage());
        }
    }

    private static @NotNull String loadResource(@NotNull String resourcePath) throws SQLException {
        try (InputStream stream = MariaSchemaMigrator.class.getClassLoader()
                .getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new SQLException("Migration resource not found: " + resourcePath);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new SQLException("Failed to read migration resource: " + resourcePath, ex);
        }
    }

    /**
     * Splits a migration file into statements and drops its comments. What is inside quotes is left alone: the
     * guarded migrations build their DDL in string literals.
     */
    static @NotNull List<String> splitStatements(@NotNull String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder(sql.length());
        char quote = 0;
        int index = 0;
        int length = sql.length();
        while (index < length) {
            char c = sql.charAt(index);
            if (quote != 0) {
                current.append(c);
                if (c == '\\' && quote != '`' && index + 1 < length) {
                    // Escaped character inside a quoted literal; consume it verbatim.
                    current.append(sql.charAt(index + 1));
                    index += 2;
                    continue;
                }
                if (c == quote) {
                    quote = 0;
                }
                index++;
                continue;
            }
            if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                current.append(c);
                index++;
                continue;
            }
            if (c == '#' || sql.startsWith("--", index)) {
                while (index < length && sql.charAt(index) != '\n') {
                    index++;
                }
                continue;
            }
            if (sql.startsWith("/*", index)) {
                int end = sql.indexOf("*/", index + 2);
                index = end < 0 ? length : end + 2;
                continue;
            }
            if (c == ';') {
                addIfNotBlank(statements, current);
                index++;
                continue;
            }
            current.append(c);
            index++;
        }
        addIfNotBlank(statements, current);
        return statements;
    }

    private static void addIfNotBlank(@NotNull List<String> statements,
                                      @NotNull StringBuilder current) {
        String candidate = current.toString().trim();
        current.setLength(0);
        if (!candidate.isEmpty()) {
            statements.add(candidate);
        }
    }
}
