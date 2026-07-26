package net.minecraftcitiesnetwork.deportation.config;

import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Exercises the real {@link ConfigManager} load path against a temporary data folder.
 *
 * <p>The merge-and-save-back is the riskiest part of the Configurate port - it is the only code that
 * writes to a file the operator owns - so it is tested directly rather than by inspection: an
 * operator file with edits, comments and a legacy section goes in, and the resulting file and
 * published records come out.
 */
class ConfigManagerTest {

    /** Captures log output so the tests can assert on the warnings operators are meant to see. */
    private static final class CapturingLogger extends Handler {

        private final List<LogRecord> records = new ArrayList<>();
        private final Logger logger = Logger.getAnonymousLogger();

        CapturingLogger() {
            this.logger.setUseParentHandlers(false);
            this.logger.addHandler(this);
        }

        @Override
        public void publish(LogRecord record) {
            this.records.add(record);
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        Logger logger() {
            return this.logger;
        }

        boolean logged(Level level, String fragment) {
            return this.records.stream()
                    .anyMatch(record -> record.getLevel().equals(level)
                            && record.getMessage() != null
                            && record.getMessage().contains(fragment));
        }

        String all() {
            StringBuilder text = new StringBuilder();
            for (LogRecord record : this.records) {
                text.append(record.getLevel()).append(": ").append(record.getMessage()).append('\n');
            }
            return text.toString();
        }
    }

    private static InputStream bundled(String name) {
        return ConfigManagerTest.class.getResourceAsStream("/" + name);
    }

    private static String bundledText(String name) {
        try (InputStream stream = bundled(name)) {
            Assertions.assertNotNull(stream, name + " is not on the test classpath");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AssertionError(ex);
        }
    }

    private static ConfigManager manager(Path dataFolder, CapturingLogger log) {
        return new ConfigManager(dataFolder, log.logger(), ConfigManagerTest::bundled);
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AssertionError(ex);
        }
    }

    private static void write(Path file, String content) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AssertionError(ex);
        }
    }

    @Nested
    @DisplayName("a fresh install")
    class FreshInstall {

        @Test
        @DisplayName("copies both resources out verbatim, comments included")
        void copiesResourcesVerbatim(@TempDir Path dataFolder) throws IOException {
            CapturingLogger log = new CapturingLogger();
            manager(dataFolder, log).load();

            // A byte-for-byte copy, then a merge that changes nothing, so the save is skipped and
            // the per-key comments the YAML backend cannot write survive on disk.
            Assertions.assertEquals(bundledText("config.yml"),
                    read(dataFolder.resolve("config.yml")));
            Assertions.assertEquals(bundledText("language.yml"),
                    read(dataFolder.resolve("language.yml")));
            Assertions.assertFalse(log.logged(Level.WARNING, "stripped its comments"),
                    "a fresh install must not rewrite the files it just copied:\n" + log.all());
        }

        @Test
        @DisplayName("publishes the shipped defaults")
        void publishesDefaults(@TempDir Path dataFolder) throws IOException {
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals(DeportationSettings.defaults(), config.settings());
            Assertions.assertEquals(DatabaseSettings.defaults(), config.databaseSettings());
            Assertions.assertEquals("<red>You don't have permission to do that.",
                    config.messages().rawFor(MessageKeys.NO_PERMISSION));
        }

        @Test
        @DisplayName("creates the data folder if it does not exist")
        void createsDataFolder(@TempDir Path parent) throws IOException {
            Path dataFolder = parent.resolve("Deportation");
            manager(dataFolder, new CapturingLogger()).load();
            Assertions.assertTrue(Files.isDirectory(dataFolder));
        }

        @Test
        @DisplayName("a second load leaves the files untouched")
        void reloadIsIdempotent(@TempDir Path dataFolder) throws IOException {
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            String afterFirst = read(dataFolder.resolve("config.yml"));
            config.load();
            Assertions.assertEquals(afterFirst, read(dataFolder.resolve("config.yml")));
        }
    }

    @Nested
    @DisplayName("accessors before load")
    class BeforeLoad {

        @Test
        @DisplayName("settings() and databaseSettings() refuse to invent a snapshot")
        void throwBeforeLoad(@TempDir Path dataFolder) {
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            Assertions.assertThrows(IllegalStateException.class, config::settings);
            Assertions.assertThrows(IllegalStateException.class, config::databaseSettings);
            Assertions.assertNotNull(config.messages(),
                    "the container is stable across reloads, so it exists before the first load");
        }
    }

    @Nested
    @DisplayName("merging jar defaults into an existing operator file")
    class Merge {

        private static final String OPERATOR_CONFIG = """
                # Our own header, written by us.
                # Do not delete.

                # We slowed the reminder down deliberately.
                reminder-ticks: 200
                deportation-group: "quarantine"
                allowed-commands:
                  - "/history"
                restrictions:
                  damage-immunity: false
                database:
                  hostname: "db.internal"
                  port: 3307
                  database: "mcn"
                  username: "mcn_user"
                  password: "s3cret"
                  arguments: "?sslMode=verify-full&trustStore=file:///etc/ssl/db.jks"
                """;

        @Test
        @DisplayName("keeps every operator value and fills in only the missing keys")
        void keepsOperatorValues(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), OPERATOR_CONFIG);
            CapturingLogger log = new CapturingLogger();
            ConfigManager config = manager(dataFolder, log);
            config.load();

            DeportationSettings settings = config.settings();
            Assertions.assertEquals(200, settings.reminderTicks());
            Assertions.assertEquals("quarantine", settings.deportationGroup());
            Assertions.assertEquals(List.of("/history"), settings.allowedCommands(),
                    "the operator's list must not gain the jar's extra entries");
            Assertions.assertFalse(settings.restrictions().damageImmunity(),
                    "the operator turned damage-immunity off");
            Assertions.assertTrue(settings.restrictions().blockBreak(),
                    "a toggle the operator never wrote defaults to true, not false");
            Assertions.assertEquals(List.of(), settings.deportCommands(),
                    "deport-commands was merged in from the jar");

            DatabaseSettings database = config.databaseSettings();
            Assertions.assertEquals("db.internal", database.hostname());
            Assertions.assertEquals(3307, database.port());
            Assertions.assertEquals("mcn", database.database());
            Assertions.assertEquals("mcn_user", database.username());
            Assertions.assertEquals("s3cret", database.password());
            Assertions.assertEquals(
                    "jdbc:mariadb://db.internal:3307/mcn?sslMode=verify-full"
                            + "&trustStore=file:///etc/ssl/db.jks",
                    database.jdbcUrl());
        }

        @Test
        @DisplayName("writes the merged keys back, keeping the operator's header")
        void savesMergedKeysAndKeepsHeader(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("config.yml");
            write(file, OPERATOR_CONFIG);
            CapturingLogger log = new CapturingLogger();
            manager(dataFolder, log).load();

            String saved = read(file);
            Assertions.assertTrue(saved.contains("# Our own header, written by us."),
                    "the operator's header must survive the rewrite:\n" + saved);
            Assertions.assertTrue(saved.contains("undeport-commands:"),
                    "the merge should have added undeport-commands:\n" + saved);
            Assertions.assertTrue(saved.contains("book-editing: true"),
                    "the merge should have added the missing restriction toggles:\n" + saved);
            Assertions.assertTrue(saved.contains("reminder-ticks: 200"),
                    "the operator's value must be written back, not the jar default:\n" + saved);
            Assertions.assertTrue(saved.contains("damage-immunity: false"), saved);
            Assertions.assertTrue(saved.contains("s3cret"),
                    "the operator's database credentials must survive the rewrite:\n" + saved);
            Assertions.assertTrue(log.logged(Level.INFO, "Merged new default entries"), log.all());
            Assertions.assertTrue(log.logged(Level.WARNING, "stripped its comments"),
                    "an operator whose comments were just deleted has to be told:\n" + log.all());
        }

        @Test
        @DisplayName("the merged file re-reads to the same values and is then left alone")
        void mergeIsStable(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("config.yml");
            write(file, OPERATOR_CONFIG);
            manager(dataFolder, new CapturingLogger()).load();
            String afterFirst = read(file);

            CapturingLogger second = new CapturingLogger();
            ConfigManager reloaded = manager(dataFolder, second);
            reloaded.load();
            Assertions.assertEquals(afterFirst, read(file),
                    "a second load must not rewrite an already-complete file");
            Assertions.assertFalse(second.logged(Level.WARNING, "stripped its comments"),
                    second.all());
            Assertions.assertEquals(200, reloaded.settings().reminderTicks());
            Assertions.assertEquals("db.internal", reloaded.databaseSettings().hostname());
        }

        @Test
        @DisplayName("a file with no header inherits the jar's")
        void inheritsJarHeader(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("config.yml");
            write(file, "reminder-ticks: 200\n");
            manager(dataFolder, new CapturingLogger()).load();
            Assertions.assertTrue(read(file).startsWith("# Deportation configuration."),
                    "the jar header should have been copied in:\n" + read(file));
        }

        @Test
        @DisplayName("non-ASCII message text survives the round trip")
        void utf8RoundTrip(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("language.yml");
            write(file, "no-permission: \"<red>Vous n'avez pas la permission — désolé ✦\"\n");
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals("<red>Vous n'avez pas la permission — désolé ✦",
                    config.messages().rawFor(MessageKeys.NO_PERMISSION));
            Assertions.assertTrue(read(file).contains("désolé ✦"),
                    "the saved file lost its non-ASCII text:\n" + read(file));
        }

        @Test
        @DisplayName("a missing message key is merged in from the jar")
        void mergesMissingMessages(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("language.yml"), "no-permission: \"nope\"\n");
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals("nope", config.messages().rawFor(MessageKeys.NO_PERMISSION));
            Assertions.assertNotEquals(MessageKeys.PLAYER_DEPORTED,
                    config.messages().rawFor(MessageKeys.PLAYER_DEPORTED),
                    "player-deported should have been merged in from the jar");
        }
    }

    @Nested
    @DisplayName("legacy mysql: section")
    class LegacyDatabaseSection {

        private static final String LEGACY_CONFIG = """
                reminder-ticks: 6000
                mysql:
                  hostname: "db.internal"
                  port: 3307
                  database: "mcn"
                  username: "mcn_user"
                  password: "s3cret"
                  arguments: "?characterEncoding=utf8&useSSL=true"
                """;

        @Test
        @DisplayName("is read instead of the merged-in defaults")
        void legacySectionIsRead(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), LEGACY_CONFIG);
            CapturingLogger log = new CapturingLogger();
            ConfigManager config = manager(dataFolder, log);
            config.load();

            DatabaseSettings database = config.databaseSettings();
            Assertions.assertEquals("db.internal", database.hostname(),
                    "reverting an operator's database host to localhost is the worst possible "
                            + "outcome of this migration");
            Assertions.assertEquals(3307, database.port());
            Assertions.assertEquals("mcn", database.database());
            Assertions.assertEquals("mcn_user", database.username());
            Assertions.assertEquals("s3cret", database.password());
        }

        @Test
        @DisplayName("has its MySQL connection arguments translated")
        void argumentsAreTranslated(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), LEGACY_CONFIG);
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            // useSSL=true would be read by MariaDB Connector/J as sslMode=VERIFY_FULL, which needs
            // a CA truststore and would fail to connect at all.
            Assertions.assertEquals("?sslMode=trust", config.databaseSettings().arguments());
            Assertions.assertEquals("jdbc:mariadb://db.internal:3307/mcn?sslMode=trust",
                    config.databaseSettings().jdbcUrl());
        }

        @Test
        @DisplayName("warns loudly, naming what it connected to")
        void warns(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), LEGACY_CONFIG);
            CapturingLogger log = new CapturingLogger();
            manager(dataFolder, log).load();
            Assertions.assertTrue(log.logged(Level.WARNING, "Migrated your legacy"), log.all());
            Assertions.assertTrue(log.logged(Level.WARNING, "db.internal:3307/mcn"), log.all());
        }

        @Test
        @DisplayName("is rewritten as database: and removed, so the next start still works")
        void migrationIsPersisted(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("config.yml");
            write(file, LEGACY_CONFIG);
            manager(dataFolder, new CapturingLogger()).load();

            String saved = read(file);
            Assertions.assertFalse(saved.contains("mysql:"),
                    "the stale section must be removed: left behind, the next start would read the "
                            + "merged-in database: defaults and silently connect to localhost\n"
                            + saved);
            Assertions.assertTrue(saved.contains("database:"), saved);

            // The regression this guards: a fallback keyed on post-merge presence fires exactly
            // once, and the *second* restart quietly reverts to localhost/root.
            CapturingLogger second = new CapturingLogger();
            ConfigManager reloaded = manager(dataFolder, second);
            reloaded.load();
            Assertions.assertEquals("db.internal", reloaded.databaseSettings().hostname());
            Assertions.assertEquals("mcn_user", reloaded.databaseSettings().username());
            Assertions.assertEquals("?sslMode=trust", reloaded.databaseSettings().arguments());
            Assertions.assertFalse(second.logged(Level.WARNING, "Migrated your legacy"),
                    "the migration must not repeat once it has been persisted:\n" + second.all());
        }

        @Test
        @DisplayName("a database: section already present wins over a leftover mysql: one")
        void modernSectionWins(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), """
                    mysql:
                      hostname: "old.host"
                      database: "old"
                    database:
                      hostname: "new.host"
                      port: 3306
                      database: "new"
                      username: "u"
                      password: ""
                      arguments: "?sslMode=trust"
                    """);
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals("new.host", config.databaseSettings().hostname());
            Assertions.assertEquals("new", config.databaseSettings().database());
        }

        @Test
        @DisplayName("a hand-written database.arguments using MySQL names is warned about, not edited")
        void handWrittenLegacyArgumentsAreWarnedAbout(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), """
                    database:
                      hostname: "localhost"
                      port: 3306
                      database: "deportation"
                      username: "root"
                      password: ""
                      arguments: "?characterEncoding=utf8&useSSL=true"
                    """);
            CapturingLogger log = new CapturingLogger();
            ConfigManager config = manager(dataFolder, log);
            config.load();
            Assertions.assertEquals("?characterEncoding=utf8&useSSL=true",
                    config.databaseSettings().arguments(),
                    "a deliberate database.arguments is the operator's to own");
            Assertions.assertTrue(log.logged(Level.WARNING, "MySQL-driver option names"), log.all());
        }
    }

    @Nested
    @DisplayName("legacy reminder.ticks")
    class LegacyReminderSection {

        @Test
        @DisplayName("is moved to reminder-ticks and honoured")
        void isMigrated(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("config.yml");
            write(file, "reminder:\n  ticks: 200\n");
            CapturingLogger log = new CapturingLogger();
            ConfigManager config = manager(dataFolder, log);
            config.load();

            Assertions.assertEquals(200, config.settings().reminderTicks(),
                    "the operator's tuned reminder period must not be reset to the default");
            Assertions.assertTrue(log.logged(Level.WARNING, "Moved your legacy"), log.all());

            String saved = read(file);
            Assertions.assertTrue(saved.contains("reminder-ticks: 200"), saved);
            Assertions.assertFalse(saved.contains("reminder:"), saved);

            ConfigManager reloaded = manager(dataFolder, new CapturingLogger());
            reloaded.load();
            Assertions.assertEquals(200, reloaded.settings().reminderTicks());
        }

        @Test
        @DisplayName("a non-positive legacy value is still clamped")
        void nonPositiveIsClamped(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), "reminder:\n  ticks: 0\n");
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals(DeportationSettings.DEFAULT_REMINDER_TICKS,
                    config.settings().reminderTicks());
        }

        @Test
        @DisplayName("reminder-ticks already present wins")
        void modernKeyWins(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), "reminder-ticks: 300\nreminder:\n  ticks: 200\n");
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals(300, config.settings().reminderTicks());
        }
    }

    @Nested
    @DisplayName("an operator file that is not valid YAML")
    class BrokenFile {

        private static final String BROKEN = """
                # Our config, which we spent an afternoon on.
                reminder-ticks: 200
                allowed-commands:
                  - "/history"
                 - "/register"
                """;

        @Test
        @DisplayName("is logged at SEVERE and never overwritten")
        void isNeverOverwritten(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("config.yml");
            write(file, BROKEN);
            CapturingLogger log = new CapturingLogger();
            ConfigManager config = manager(dataFolder, log);
            config.load();

            Assertions.assertEquals(BROKEN, read(file),
                    "overwriting a file we could not parse would destroy the operator's work");
            Assertions.assertTrue(log.logged(Level.SEVERE, "Could not parse config.yml"), log.all());
            Assertions.assertFalse(log.logged(Level.INFO, "Merged new default entries"), log.all());
        }

        @Test
        @DisplayName("falls back to the bundled defaults in memory so the plugin still enables")
        void fallsBackToDefaults(@TempDir Path dataFolder) throws IOException {
            write(dataFolder.resolve("config.yml"), BROKEN);
            ConfigManager config = manager(dataFolder, new CapturingLogger());
            config.load();
            Assertions.assertEquals(DeportationSettings.defaults(), config.settings());
            Assertions.assertEquals(DatabaseSettings.defaults(), config.databaseSettings());
        }

        @Test
        @DisplayName("a broken language.yml still leaves the messages readable")
        void brokenLanguageFallsBack(@TempDir Path dataFolder) throws IOException {
            Path file = dataFolder.resolve("language.yml");
            write(file, "no-permission: \"nope\"\n  bad-indent: true\n");
            CapturingLogger log = new CapturingLogger();
            ConfigManager config = manager(dataFolder, log);
            config.load();
            Assertions.assertTrue(log.logged(Level.SEVERE, "Could not parse language.yml"),
                    log.all());
            Assertions.assertEquals("<red>You don't have permission to do that.",
                    config.messages().rawFor(MessageKeys.NO_PERMISSION));
        }
    }
}
