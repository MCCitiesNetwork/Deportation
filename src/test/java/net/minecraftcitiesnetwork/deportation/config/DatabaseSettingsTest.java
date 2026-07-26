package net.minecraftcitiesnetwork.deportation.config;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

class DatabaseSettingsTest {

    private static DatabaseSettings of(String hostname, int port, String database,
                                       String username, String password, String arguments) {
        return new DatabaseSettings(hostname, port, database, username, password, arguments);
    }

    private static String shippedConfigText() {
        try (InputStream stream = DatabaseSettingsTest.class.getResourceAsStream("/config.yml")) {
            Assertions.assertNotNull(stream, "config.yml is not on the test classpath");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AssertionError("Could not read the shipped config.yml", ex);
        }
    }

    private static ConfigurationNode shippedDatabaseSection() {
        try (InputStream stream = DatabaseSettingsTest.class.getResourceAsStream("/config.yml")) {
            Assertions.assertNotNull(stream, "config.yml is not on the test classpath");
            return YamlConfigurationLoader.builder()
                    .nodeStyle(NodeStyle.BLOCK)
                    .source(() -> new java.io.BufferedReader(
                            new java.io.InputStreamReader(stream, StandardCharsets.UTF_8)))
                    .build()
                    .load()
                    .node("database");
        } catch (ConfigurateException ex) {
            throw new AssertionError("Shipped config.yml is not valid YAML", ex);
        } catch (IOException ex) {
            throw new AssertionError("Could not read the shipped config.yml", ex);
        }
    }

    @Nested
    @DisplayName("shipped config.yml mirrors the code defaults")
    class ShippedDefaults {

        @Test
        @DisplayName("every database key equals its DEFAULT_ constant")
        void shippedValuesMatchConstants() {
            ConfigurationNode section = shippedDatabaseSection();
            Assertions.assertEquals(DatabaseSettings.DEFAULT_HOSTNAME,
                    section.node("hostname").getString());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_PORT,
                    section.node("port").getInt(-1));
            Assertions.assertEquals(DatabaseSettings.DEFAULT_DATABASE,
                    section.node("database").getString());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_USERNAME,
                    section.node("username").getString());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_PASSWORD,
                    section.node("password").getString());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_ARGUMENTS,
                    section.node("arguments").getString());
        }

        @Test
        @DisplayName("the shipped section deserializes to defaults()")
        void shippedSectionDeserializesToDefaults() {
            DatabaseSettings loaded = Assertions.assertDoesNotThrow(
                    () -> shippedDatabaseSection().get(DatabaseSettings.class));
            Assertions.assertEquals(DatabaseSettings.defaults(), loaded);
        }

        @Test
        @DisplayName("the shipped default does not use a MySQL-only option name")
        void shippedArgumentsAreMariaDbSpellings() {
            Assertions.assertFalse(DatabaseSettings.defaults().hasLegacyMySqlArguments(),
                    "the shipped arguments must not use MySQL Connector/J spellings: "
                            + DatabaseSettings.DEFAULT_ARGUMENTS);
        }

        @Test
        @DisplayName("the shipped default is not a certificate-verifying mode")
        void shippedArgumentsDoNotVerify() {
            // A verifying mode needs a CA truststore, so shipping one would break every existing
            // localhost install on upgrade.
            String arguments = DatabaseSettings.DEFAULT_ARGUMENTS.toLowerCase(java.util.Locale.ROOT);
            Assertions.assertTrue(arguments.contains("sslmode=trust"),
                    "expected sslMode=trust, got " + DatabaseSettings.DEFAULT_ARGUMENTS);
            Assertions.assertFalse(arguments.contains("verify"),
                    "the shipped default must not verify certificates: "
                            + DatabaseSettings.DEFAULT_ARGUMENTS);
        }

        @Test
        @DisplayName("the arguments comment documents verify-full as the hardened alternative")
        void hardenedAlternativeIsDocumented() {
            String text = shippedConfigText();
            Assertions.assertTrue(text.contains("verify-full"),
                    "config.yml must document verify-full as the hardened sslMode");
            Assertions.assertTrue(text.contains("trustStore"),
                    "config.yml must name the MariaDB truststore option, not MySQL's "
                            + "trustCertificateKeyStoreUrl");
            Assertions.assertFalse(text.contains("trustCertificateKeyStoreUrl"),
                    "config.yml still tells operators to use the MySQL truststore option name");
        }
    }

    @Nested
    @DisplayName("jdbcUrl")
    class JdbcUrl {

        @Test
        @DisplayName("uses the mariadb scheme with host, port, database and arguments")
        void buildsFullUrl() {
            Assertions.assertEquals(
                    "jdbc:mariadb://db.internal:3307/mcn?sslMode=trust",
                    of("db.internal", 3307, "mcn", "u", "p", "?sslMode=trust").jdbcUrl());
        }

        @Test
        @DisplayName("the defaults produce the expected localhost URL")
        void defaultUrl() {
            Assertions.assertEquals("jdbc:mariadb://localhost:3306/deportation?sslMode=trust",
                    DatabaseSettings.defaults().jdbcUrl());
        }

        @Test
        @DisplayName("a missing leading question mark is supplied")
        void addsMissingQuestionMark() {
            Assertions.assertEquals("jdbc:mariadb://localhost:3306/deportation?sslMode=trust",
                    of("localhost", 3306, "deportation", "u", "p", "sslMode=trust").jdbcUrl());
        }

        @Test
        @DisplayName("empty arguments produce no query string at all")
        void emptyArguments() {
            Assertions.assertEquals("jdbc:mariadb://localhost:3306/deportation",
                    of("localhost", 3306, "deportation", "u", "p", "").jdbcUrl());
        }

        @Test
        @DisplayName("multiple arguments are passed through verbatim")
        void multipleArguments() {
            Assertions.assertEquals(
                    "jdbc:mariadb://h:3306/d?sslMode=verify-full&trustStore=file:///t.jks",
                    of("h", 3306, "d", "u", "p",
                            "?sslMode=verify-full&trustStore=file:///t.jks").jdbcUrl());
        }
    }

    @Nested
    @DisplayName("compact constructor clamping")
    class Clamping {

        @ParameterizedTest
        @ValueSource(ints = {0, -1, 65536, Integer.MIN_VALUE, Integer.MAX_VALUE})
        @DisplayName("a port outside 1-65535 is clamped to the default")
        void portClamped(int port) {
            Assertions.assertEquals(DatabaseSettings.DEFAULT_PORT,
                    of("h", port, "d", "u", "p", "").port());
        }

        @Test
        @DisplayName("a valid port is kept as written")
        void portKept() {
            Assertions.assertEquals(3307, of("h", 3307, "d", "u", "p", "").port());
        }

        @Test
        @DisplayName("nulls are replaced with the documented defaults, never propagated")
        void nullsReplaced() {
            DatabaseSettings nulls = of(null, 0, null, null, null, null);
            Assertions.assertEquals(DatabaseSettings.DEFAULT_HOSTNAME, nulls.hostname());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_PORT, nulls.port());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_DATABASE, nulls.database());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_USERNAME, nulls.username());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_PASSWORD, nulls.password());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_ARGUMENTS, nulls.arguments());
        }

        @Test
        @DisplayName("blank host/database/username fall back, and are trimmed otherwise")
        void blanksAndWhitespace() {
            Assertions.assertEquals(DatabaseSettings.DEFAULT_HOSTNAME,
                    of("   ", 1, "d", "u", "p", "").hostname());
            Assertions.assertEquals("db.internal",
                    of("  db.internal  ", 1, "d", "u", "p", "").hostname());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_DATABASE,
                    of("h", 1, " ", "u", "p", "").database());
            Assertions.assertEquals(DatabaseSettings.DEFAULT_USERNAME,
                    of("h", 1, "d", "", "p", "").username());
        }

        @Test
        @DisplayName("an explicitly empty arguments string is honoured, not overwritten")
        void emptyArgumentsAreDeliberate() {
            // Only a *missing* value falls back to the default: "no extra JDBC options" is a
            // legitimate thing for an operator to ask for.
            Assertions.assertEquals("", of("h", 1, "d", "u", "p", "").arguments());
        }

        @Test
        @DisplayName("an empty password is preserved")
        void emptyPassword() {
            Assertions.assertEquals("", of("h", 1, "d", "u", "", "").password());
        }
    }

    @Nested
    @DisplayName("MySQL to MariaDB argument translation")
    class ArgumentModernization {

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                // The old shipped default. useSSL=true meant "encrypt, do not verify" under the
                // MySQL driver; MariaDB Connector/J would read it as sslMode=VERIFY_FULL.
                "?characterEncoding=utf8&useSSL=true | ?sslMode=trust",
                "?useSSL=true                        | ?sslMode=trust",
                "?useSSL=false                       | ?sslMode=disable",
                "?useSSL=1                           | ?sslMode=trust",
                "?useSSL=0                           | ?sslMode=disable",
                // characterEncoding does not exist in Connector/J 3.x; the driver is always utf8mb4.
                "?characterEncoding=utf8             | ''",
                "?useUnicode=true&characterEncoding=UTF-8 | ''",
                // MySQL truststore option names have MariaDB equivalents.
                "?useSSL=true&trustCertificateKeyStoreUrl=file:///t.jks | ?sslMode=trust&trustStore=file:///t.jks",
                "?trustCertificateKeyStorePassword=changeit | ?trustStorePassword=changeit",
                // Anything already correct, or unrecognised, is passed through untouched.
                "?sslMode=trust                      | ?sslMode=trust",
                "?sslMode=verify-full                | ?sslMode=verify-full",
                "?connectionCollation=utf8mb4_unicode_ci | ?connectionCollation=utf8mb4_unicode_ci",
                "?tcpKeepAlive=true&socketTimeout=30000 | ?tcpKeepAlive=true&socketTimeout=30000",
        })
        @DisplayName("translates the option names whose meaning changed")
        void translates(String legacy, String expected) {
            Assertions.assertEquals(expected == null ? "" : expected,
                    DatabaseSettings.modernizeArguments(legacy.trim()));
        }

        @Test
        @DisplayName("a leading question mark is optional on input and always present on output")
        void questionMarkOptional() {
            Assertions.assertEquals("?sslMode=trust",
                    DatabaseSettings.modernizeArguments("useSSL=true"));
        }

        @Test
        @DisplayName("an empty or blank argument string is left alone")
        void blankUntouched() {
            Assertions.assertEquals("", DatabaseSettings.modernizeArguments(""));
            Assertions.assertEquals("?", DatabaseSettings.modernizeArguments("?"));
        }

        @Test
        @DisplayName("modernized() keeps every other field and returns this when nothing changed")
        void modernizedKeepsEverythingElse() {
            DatabaseSettings legacy = of("db.internal", 3307, "mcn", "mcn_user", "s3cret",
                    "?characterEncoding=utf8&useSSL=true");
            DatabaseSettings migrated = legacy.modernized();
            Assertions.assertEquals("?sslMode=trust", migrated.arguments());
            Assertions.assertEquals("db.internal", migrated.hostname());
            Assertions.assertEquals(3307, migrated.port());
            Assertions.assertEquals("mcn", migrated.database());
            Assertions.assertEquals("mcn_user", migrated.username());
            Assertions.assertEquals("s3cret", migrated.password());

            DatabaseSettings alreadyModern = DatabaseSettings.defaults();
            Assertions.assertSame(alreadyModern, alreadyModern.modernized());
        }

        @ParameterizedTest
        @ValueSource(strings = {"?useSSL=true", "?characterEncoding=utf8",
                "?trustCertificateKeyStoreUrl=file:///t.jks",
                "?trustCertificateKeyStorePassword=x"})
        @DisplayName("hasLegacyMySqlArguments spots each MySQL-only spelling")
        void detectsLegacySpellings(String arguments) {
            Assertions.assertTrue(of("h", 1, "d", "u", "p", arguments).hasLegacyMySqlArguments());
        }

        @ParameterizedTest
        @ValueSource(strings = {"?sslMode=trust", "?sslMode=verify-full&trustStore=file:///t.jks",
                "", "?connectionCollation=utf8mb4_general_ci"})
        @DisplayName("hasLegacyMySqlArguments is false for MariaDB spellings")
        void acceptsMariaDbSpellings(String arguments) {
            Assertions.assertFalse(of("h", 1, "d", "u", "p", arguments).hasLegacyMySqlArguments());
        }
    }

    @Nested
    @DisplayName("toString")
    class Redaction {

        @Test
        @DisplayName("never prints the password")
        void redactsPassword() {
            String rendered = of("h", 1, "d", "u", "hunter2", "?sslMode=trust").toString();
            Assertions.assertFalse(rendered.contains("hunter2"),
                    "the record's toString leaked the database password: " + rendered);
            Assertions.assertTrue(rendered.contains("<redacted>"), rendered);
        }

        @Test
        @DisplayName("distinguishes an empty password from a set one")
        void marksEmptyPassword() {
            Assertions.assertTrue(of("h", 1, "d", "u", "", "").toString().contains("<empty>"));
        }
    }
}
