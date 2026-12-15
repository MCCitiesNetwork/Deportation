package com.minecraftcitiesnetwork.deportation.data.maria;

import com.minecraftcitiesnetwork.deportation.config.DatabaseSettings;
import com.minecraftcitiesnetwork.deportation.data.DeportationRepository;
import com.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

class MariaSchemaMigratorTest extends AbstractDatabaseTest {

    private static final String SCHEMA = "migrator_test";
    private static final String UUID_A = "aaaaaaaa-0000-0000-0000-000000000001";
    private static final String UUID_B = "bbbbbbbb-0000-0000-0000-000000000002";

    private static final List<String> LATEST = MariaSchemaMigrator.defaultMigrations().stream()
            .map(step -> String.valueOf(step.version())).toList();

    /** The table exactly as 1.x created it, with no version table beside it. */
    private static final String LEGACY_DDL = """
            CREATE TABLE deported_players (
                uuid VARCHAR(36) NOT NULL PRIMARY KEY,
                reason TEXT NOT NULL,
                time_to_release BIGINT NULL,
                libertybans_punishment_id BIGINT NULL,
                online BOOLEAN DEFAULT FALSE,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            )
            """;

    @BeforeEach
    void emptySchema() throws SQLException {
        recreateSchema(SCHEMA);
    }

    private static @NotNull List<DeportedPlayer> migrateAndLoad() throws SQLException {
        try (DeportationRepository repository = repository(SCHEMA)) {
            repository.initialize();
            return repository.loadAll();
        }
    }

    private static @NotNull List<String> versions() throws SQLException {
        return column(SCHEMA, "SELECT version FROM deportation_schema_version ORDER BY version");
    }

    private static @NotNull List<String> columns(@NotNull String table) throws SQLException {
        return column(SCHEMA, "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = '"
                + SCHEMA + "' AND TABLE_NAME = '" + table + "' ORDER BY ORDINAL_POSITION");
    }

    @Test
    void everyMigrationFileIsInTheList() throws IOException, URISyntaxException {
        URL directory = MariaSchemaMigrator.class.getClassLoader().getResource("sql/migrations");
        try (Stream<Path> files = Files.list(Path.of(directory.toURI()))) {
            Assertions.assertEquals(
                    MariaSchemaMigrator.defaultMigrations().stream()
                            .map(MariaSchemaMigrator.MigrationStep::resourcePath).sorted().toList(),
                    // macOS leaves "._" files on some drives.
                    files.map(file -> file.getFileName().toString())
                            .filter(name -> !name.startsWith(".")).sorted().toList());
        }
    }

    @Test
    void anEmptyDatabaseReachesTheLatestVersion() throws SQLException {
        Assertions.assertEquals(List.of(), migrateAndLoad());

        Assertions.assertEquals(LATEST, versions());
        Assertions.assertEquals(List.of("uuid", "player_name", "reason", "time_to_release",
                "libertybans_punishment_id", "created_at", "deportation_group"), columns("deported_players"));
    }

    @Test
    void aLegacyTableKeepsItsRowsAndItsSentinelsBecomeNull() throws SQLException {
        execute(SCHEMA, LEGACY_DDL,
                "INSERT INTO deported_players VALUES ('" + UUID_A + "', 'permanent', -1, 0, TRUE, NULL)",
                "INSERT INTO deported_players VALUES ('" + UUID_B
                        + "', 'timed', 1900000000000, 7, NULL, '2025-01-02 03:04:05')");

        List<DeportedPlayer> rows = migrateAndLoad();

        DeportedPlayer permanent = find(rows, UUID_A);
        Assertions.assertNull(permanent.releaseAt());
        Assertions.assertNull(permanent.libertyBansPunishmentId());
        Assertions.assertNull(permanent.playerName());
        Assertions.assertNull(permanent.group());
        DeportedPlayer timed = find(rows, UUID_B);
        Assertions.assertNotNull(timed.releaseAt());
        Assertions.assertEquals(1_900_000_000_000L, timed.releaseAt().toEpochMilli());
        Assertions.assertEquals(7L, timed.libertyBansPunishmentId());
        Assertions.assertFalse(columns("deported_players").contains("online"));
    }

    private static @NotNull DeportedPlayer find(@NotNull List<DeportedPlayer> rows, @NotNull String uuid) {
        return rows.stream().filter(row -> row.uuid().equals(UUID.fromString(uuid))).findFirst().orElseThrow();
    }

    @Test
    void aSecondStartAppliesNothing() throws SQLException {
        migrateAndLoad();
        List<String> applied = column(SCHEMA, "SELECT applied_at FROM deportation_schema_version ORDER BY version");

        migrateAndLoad();

        Assertions.assertEquals(applied,
                column(SCHEMA, "SELECT applied_at FROM deportation_schema_version ORDER BY version"));
    }

    /** DDL commits implicitly, so a crash can leave a step applied but unrecorded. */
    @Test
    void everyStepReplaysAfterACrashBeforeItsVersionWasRecorded() throws SQLException {
        List<MariaSchemaMigrator.MigrationStep> steps = MariaSchemaMigrator.defaultMigrations();
        for (int crashedAt = 1; crashedAt <= steps.size(); crashedAt++) {
            recreateSchema(SCHEMA);
            DatabaseSettings settings = settings(SCHEMA);
            MariaSchemaMigrator.migrate(
                    new UnpooledDataSource("org.mariadb.jdbc.Driver", settings.jdbcUrl(),
                            settings.username(), settings.password()),
                    steps.subList(0, crashedAt), logger());
            execute(SCHEMA, "DELETE FROM deportation_schema_version WHERE version = " + crashedAt);

            Assertions.assertDoesNotThrow(MariaSchemaMigratorTest::migrateAndLoad, "crashed in V" + crashedAt);

            Assertions.assertEquals(LATEST, versions());
        }
    }

    @Test
    void aDatabaseNewerThanThePluginIsRefused() throws SQLException {
        migrateAndLoad();
        execute(SCHEMA, "INSERT INTO deportation_schema_version (version, description) VALUES (99, 'future')");

        SQLException refused = Assertions.assertThrows(SQLException.class, MariaSchemaMigratorTest::migrateAndLoad);

        Assertions.assertTrue(
                refused.getMessage().contains("newer than the maximum supported version " + LATEST.getLast()),
                refused.getMessage());
    }

    @Test
    void anotherPluginsSchemaVersionTableIsIgnored() throws SQLException {
        execute(SCHEMA, "CREATE TABLE schema_version (version INT)", "INSERT INTO schema_version VALUES (14)");

        migrateAndLoad();

        Assertions.assertEquals(List.of("14"), column(SCHEMA, "SELECT version FROM schema_version"));
    }

    @Test
    void semicolonsAndCommentMarkersInsideQuotesDoNotSplitAStatement() {
        Assertions.assertEquals(List.of("SET @a = 'x; -- y'", "SELECT `a;b`, \"c#d\"", "SELECT 'it\\'s; ok'"),
                MariaSchemaMigrator.splitStatements("""
                        -- a comment; with a semicolon
                        SET @a = 'x; -- y';
                        # another
                        /* block; comment */ SELECT `a;b`, "c#d";
                        ;
                        SELECT 'it\\'s; ok'
                        """));
    }
}
