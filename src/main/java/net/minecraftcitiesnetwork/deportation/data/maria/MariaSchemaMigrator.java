package net.minecraftcitiesnetwork.deportation.data.maria;

import org.jetbrains.annotations.NotNull;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * Versioned schema migrator for MariaDB, modelled on realty's {@code MariaSchemaMigrator}.
 *
 * <h2>What is ported from realty, and why</h2>
 * <ul>
 *   <li><b>The downgrade guard.</b> If the database records a version newer than this build knows
 *       about, refuse to run rather than corrupting a newer schema with older DDL.</li>
 *   <li><b>DDL and version row committed together.</b> Each step's statements and its version insert
 *       share one transaction and one {@code commit()}, so a crash cannot record a migration that did
 *       not fully apply.</li>
 *   <li><b>Every statement's result is drained.</b> {@code Statement.execute} surfaces only the first
 *       result; without
 *       {@code while (statement.getMoreResults() || statement.getUpdateCount() != -1)} an error from a
 *       later statement in the same execute is silently swallowed.</li>
 * </ul>
 *
 * <h2>What differs from realty, deliberately</h2>
 * <ul>
 *   <li><b>The version table is {@code deportation_schema_version}, not {@code schema_version}.</b>
 *       Not cosmetic: realty uses {@code schema_version} and is already at version 14. Point this
 *       plugin at a database shared with realty and a shared table would read as version 14, trip the
 *       downgrade guard above, and brick the plugin permanently — or worse, realty would read our
 *       version 4 and try to re-apply ten migrations. Two names, two tables, no interference.</li>
 *   <li><b>Statements are split in Java, not by {@code allowMultiQueries}.</b> realty opens a second
 *       pool with {@code allowMultiQueries=true} and executes each file as one multi-statement batch;
 *       this migrator reuses the plugin's existing pool and executes each statement separately, so
 *       every failure is attributed to the statement that caused it and no server-side flag has to be
 *       present in the operator's JDBC {@code arguments}. The {@code getMoreResults()} drain is kept
 *       anyway: it costs nothing, and a single {@code EXECUTE} of a prepared statement can still
 *       produce more than one result.</li>
 * </ul>
 *
 * <h2>The DDL caveat, stated plainly</h2>
 * MySQL and MariaDB have no transactional DDL — an {@code ALTER TABLE} implicitly commits. The
 * commit-together guarantee above therefore only truly covers the <em>version row</em>. Every
 * migration resource is consequently written to be <strong>re-runnable</strong>: structural changes
 * are guarded on {@code information_schema} lookups and data fixes are idempotent by construction. A
 * crash mid-step leaves the recorded version unchanged and the step safely replays on the next start.
 */
public final class MariaSchemaMigrator {

    /**
     * Classpath directory holding the migration resources. A classpath location, <em>not</em> a
     * filesystem path — {@link #migrate} resolves each step against it and loads it through the
     * classloader, so the resources are read out of the plugin jar.
     */
    public static final Path DEFAULT_MIGRATION_DIR = Path.of("sql", "migrations");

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
            new MigrationStep(4, "deportation history", "V4__history.sql")
    );

    private MariaSchemaMigrator() {
    }

    /**
     * One migration: a monotonically increasing version, a human description recorded in
     * {@code deportation_schema_version}, and the resource holding its SQL.
     *
     * @param version      version number, unique and increasing
     * @param description  short description recorded alongside the version
     * @param resourcePath file name inside the migration directory
     */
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
     * @param dataSource   pool to migrate through; the plugin's own pool is reused rather than
     *                     opening a second one
     * @param migrationDir classpath directory holding the resources, e.g.
     *                     {@link #DEFAULT_MIGRATION_DIR}
     * @param steps        migrations to consider, ascending by version
     * @param logger       logger for per-step progress
     * @throws SQLException on any SQL failure, on a missing or unreadable migration resource, or when
     *                      the recorded schema version is newer than this build supports
     */
    public static void migrate(@NotNull DataSource dataSource,
                               @NotNull Path migrationDir,
                               @NotNull List<MigrationStep> steps,
                               @NotNull Logger logger) throws SQLException {
        Objects.requireNonNull(dataSource, "dataSource");
        Objects.requireNonNull(migrationDir, "migrationDir");
        Objects.requireNonNull(steps, "steps");
        Objects.requireNonNull(logger, "logger");

        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(BOOTSTRAP_DDL);
                }
                connection.commit();

                int currentVersion = readVersion(connection);

                int maxSupportedVersion = steps.stream()
                        .mapToInt(MigrationStep::version)
                        .max()
                        .orElse(0);
                if (currentVersion > maxSupportedVersion) {
                    throw new SQLException("Database schema version " + currentVersion
                            + " is newer than the maximum supported version " + maxSupportedVersion
                            + ". Please update the plugin.");
                }

                for (MigrationStep step : steps) {
                    if (step.version() <= currentVersion) {
                        continue;
                    }
                    applyStep(connection, migrationDir, step);
                    logger.info("Applied migration V" + step.version() + ": " + step.description());
                }
            } catch (SQLException | RuntimeException ex) {
                rollbackQuietly(connection, logger);
                throw ex;
            } finally {
                try {
                    connection.setAutoCommit(previousAutoCommit);
                } catch (SQLException ignored) {
                    // The connection is being returned to the pool, which resets auto-commit anyway.
                }
            }
        }
    }

    private static int readVersion(@NotNull Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(SELECT_VERSION)) {
            if (!resultSet.next()) {
                return 0;
            }
            return resultSet.getInt(1);
        }
    }

    private static void applyStep(@NotNull Connection connection, @NotNull Path migrationDir,
                                  @NotNull MigrationStep step) throws SQLException {
        // Resolved as a classpath location, so '/' always, even when running on Windows.
        String resourcePath = migrationDir.resolve(step.resourcePath()).toString().replace('\\', '/');
        List<String> statements = splitStatements(loadResource(resourcePath));
        if (statements.isEmpty()) {
            throw new SQLException("Migration V" + step.version() + " ("
                    + step.resourcePath() + ") contains no statements");
        }
        try (Statement statement = connection.createStatement()) {
            for (String single : statements) {
                // One statement per execute, so every failure is reported against the statement that
                // caused it and nothing hides behind an earlier success.
                statement.execute(single);
                // Drain any further results this statement produced. execute() only exposes the
                // first, so without this loop an error raised by anything after it is never seen.
                while (statement.getMoreResults() || statement.getUpdateCount() != -1) {
                    // Iterate until exhausted.
                }
            }
        }
        try (PreparedStatement insert = connection.prepareStatement(INSERT_VERSION)) {
            insert.setInt(1, step.version());
            insert.setString(2, step.description());
            insert.executeUpdate();
        }
        // DDL plus version row: one commit, so the recorded version and the schema agree. On
        // MySQL/MariaDB the DDL has already implicitly committed, which is why every resource above
        // is re-runnable.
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
            // Converted rather than declared: Database#initializeSchema promises callers a single
            // checked exception type so the plugin has one catch block to disable itself from.
            throw new SQLException("Failed to read migration resource: " + resourcePath, ex);
        }
    }

    /**
     * Splits a migration resource into individual statements, stripping {@code --} and {@code #} line
     * comments and {@code /*}&#42;{@code /} block comments. Quoted literals and backtick-quoted
     * identifiers are tracked so a {@code ;} or {@code --} inside them is never treated as a
     * delimiter — the guarded-DDL migrations build {@code ALTER TABLE} text inside string literals,
     * and V2 in particular would be split mid-literal without this.
     *
     * @param sql raw resource text
     * @return the non-blank statements, in order, without their trailing semicolons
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
            if (c == '-' && index + 1 < length && sql.charAt(index + 1) == '-') {
                while (index < length && sql.charAt(index) != '\n') {
                    index++;
                }
                continue;
            }
            if (c == '#') {
                while (index < length && sql.charAt(index) != '\n') {
                    index++;
                }
                continue;
            }
            if (c == '/' && index + 1 < length && sql.charAt(index + 1) == '*') {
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
