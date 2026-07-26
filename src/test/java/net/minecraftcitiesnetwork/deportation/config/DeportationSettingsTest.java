package net.minecraftcitiesnetwork.deportation.config;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

class DeportationSettingsTest {

    private static final List<String> RESTRICTION_KEYS = List.of(
            "damage-immunity", "block-break", "block-place", "interact", "inventory",
            "item-pickup", "item-drop", "chat", "commands", "sign-editing", "book-editing");

    /** The {@code config.yml} that is actually bundled into the jar, loaded through Configurate. */
    private static CommentedConfigurationNode shippedConfig() {
        try (InputStream stream = DeportationSettingsTest.class.getResourceAsStream("/config.yml")) {
            Assertions.assertNotNull(stream, "config.yml is not on the test classpath");
            return YamlConfigurationLoader.builder()
                    .nodeStyle(NodeStyle.BLOCK)
                    .defaultOptions(options -> options.serializers(builder -> builder
                            .register(DeportationSettings.JoinLocation.class,
                                    new DeportationSettings.JoinLocation.Serializer(
                                            java.util.logging.Logger.getLogger("test")))
                            .register(DeportationSettings.Restrictions.class,
                                    new DeportationSettings.Restrictions.Serializer())))
                    .source(() -> new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8)))
                    .build()
                    .load();
        } catch (ConfigurateException ex) {
            throw new AssertionError("Shipped config.yml is not valid YAML", ex);
        } catch (IOException ex) {
            throw new AssertionError("Could not read the shipped config.yml", ex);
        }
    }

    /** The shipped {@code config.yml} as raw text, for assertions about its comments. */
    private static String shippedConfigText() {
        try (InputStream stream = DeportationSettingsTest.class.getResourceAsStream("/config.yml")) {
            Assertions.assertNotNull(stream, "config.yml is not on the test classpath");
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AssertionError("Could not read the shipped config.yml", ex);
        }
    }

    private static DeportationSettings settings(int reminderTicks) {
        return new DeportationSettings(reminderTicks, "deported", List.of(), List.of(), List.of(),
                null, DeportationSettings.Restrictions.allEnabled());
    }

    @Nested
    @DisplayName("shipped config.yml mirrors the code defaults")
    class ShippedDefaults {

        @Test
        @DisplayName("reminder-ticks equals DEFAULT_REMINDER_TICKS")
        void reminderTicksMatch() {
            // The exact drift this rewrite fixes: the yml shipped 6000 while the code fell back
            // to 12000, so the effective default depended on whether the file existed on disk.
            Assertions.assertEquals(DeportationSettings.DEFAULT_REMINDER_TICKS,
                    shippedConfig().node("reminder-ticks").getInt(-1));
        }

        @Test
        @DisplayName("the reminder-ticks comment quotes the same number as the value")
        void reminderTicksCommentMatches() {
            // Half of the original bug was documentation: an operator reads the comment, not the
            // constant. Pin every number the comment claims is the default.
            String text = shippedConfigText();
            Matcher block = Pattern
                    .compile("((?:^#[^\\n]*\\n)+)^reminder-ticks:", Pattern.MULTILINE)
                    .matcher(text);
            Assertions.assertTrue(block.find(), "reminder-ticks has no comment block above it");
            String comment = block.group(1);
            String expected = Integer.toString(DeportationSettings.DEFAULT_REMINDER_TICKS);
            Assertions.assertTrue(comment.contains(expected),
                    "the reminder-ticks comment never mentions " + expected + ": " + comment);
            List<String> wrongNumbers = new ArrayList<>();
            Matcher numbers = Pattern.compile("\\b(\\d{3,})\\b").matcher(comment);
            while (numbers.find()) {
                if (!numbers.group(1).equals(expected)) {
                    wrongNumbers.add(numbers.group(1));
                }
            }
            Assertions.assertTrue(wrongNumbers.isEmpty(),
                    "the reminder-ticks comment quotes a tick count that is not "
                            + expected + ": " + wrongNumbers);
        }

        @Test
        @DisplayName("deportation-group equals DEFAULT_GROUP")
        void groupMatches() {
            Assertions.assertEquals(DeportationSettings.DEFAULT_GROUP,
                    shippedConfig().node("deportation-group").getString());
        }

        @Test
        @DisplayName("allowed-commands equals DEFAULT_ALLOWED_COMMANDS")
        void allowedCommandsMatch() throws ConfigurateException {
            Assertions.assertEquals(DeportationSettings.DEFAULT_ALLOWED_COMMANDS,
                    shippedConfig().node("allowed-commands").getList(String.class));
        }

        @Test
        @DisplayName("every restriction key is present and defaults to true")
        void restrictionsAreAllPresentAndTrue() {
            ConfigurationNode section = shippedConfig().node("restrictions");
            Assertions.assertFalse(section.virtual(), "config.yml has no restrictions section");
            List<String> problems = new ArrayList<>();
            for (String key : RESTRICTION_KEYS) {
                ConfigurationNode toggle = section.node(key);
                if (toggle.virtual() || !(toggle.raw() instanceof Boolean)) {
                    problems.add(key + " is missing or not a boolean");
                } else if (!toggle.getBoolean()) {
                    problems.add(key + " does not default to true");
                }
            }
            Assertions.assertTrue(problems.isEmpty(), "restrictions section: " + problems);
            Assertions.assertEquals(RESTRICTION_KEYS.size(), section.childrenMap().size(),
                    "restrictions section has unexpected extra keys: "
                            + section.childrenMap().keySet());
        }

        @Test
        @DisplayName("there is exactly one Restrictions component per restrictions key")
        void oneComponentPerRestrictionKey() {
            // RESTRICTION_KEYS is pinned against the shipped file by
            // restrictionsAreAllPresentAndTrue, so counting against it here catches a component
            // added to the record without a yml key, or the reverse.
            Assertions.assertEquals(RESTRICTION_KEYS.size(),
                    DeportationSettings.Restrictions.class.getRecordComponents().length,
                    "there is not exactly one Restrictions component per restrictions key");
        }

        @Test
        @DisplayName("the whole file deserializes to the code defaults")
        void deserializesToDefaults() {
            DeportationSettings loaded =
                    Assertions.assertDoesNotThrow(() -> shippedConfig().get(DeportationSettings.class));
            Assertions.assertNotNull(loaded);
            Assertions.assertEquals(DeportationSettings.DEFAULT_REMINDER_TICKS,
                    loaded.reminderTicks());
            Assertions.assertEquals(DeportationSettings.DEFAULT_GROUP, loaded.deportationGroup());
            Assertions.assertEquals(DeportationSettings.Restrictions.allEnabled(),
                    loaded.restrictions());
            Assertions.assertNull(loaded.joinLocation(),
                    "deport-join-location ships disabled, so it must deserialize to null");
            Assertions.assertEquals(DeportationSettings.DEFAULT_ALLOWED_COMMANDS,
                    loaded.allowedCommands());
            Assertions.assertEquals(List.of(), loaded.deportCommands());
            Assertions.assertEquals(List.of(), loaded.undeportCommands());
        }

        @Test
        @DisplayName("the shipped file deserializes to exactly defaults()")
        void deserializesToDefaultsExactly() {
            // defaults() is what the plugin runs on when the operator's file cannot be parsed. If it
            // drifts from the shipped file, a YAML typo silently changes behaviour rather than just
            // logging an error.
            DeportationSettings loaded =
                    Assertions.assertDoesNotThrow(() -> shippedConfig().get(DeportationSettings.class));
            Assertions.assertEquals(DeportationSettings.defaults(), loaded);
        }

        @Test
        @DisplayName("the database section replaced the mysql section")
        void databaseSectionIsRenamed() {
            CommentedConfigurationNode config = shippedConfig();
            Assertions.assertTrue(config.node("mysql").virtual(),
                    "the mysql section was renamed to database in 2.0; the shipped file must not "
                            + "still declare it, or the legacy migration would fire on a fresh "
                            + "install");
            Assertions.assertFalse(config.node("database").virtual(),
                    "config.yml has no database section");
        }

        @Test
        @DisplayName("the dead mysql.close option is gone")
        void mysqlCloseIsRemoved() {
            Assertions.assertTrue(shippedConfig().node("mysql", "close").virtual(),
                    "mysql.close was read but never used, and its comment misled operators");
            Assertions.assertTrue(shippedConfig().node("database", "close").virtual(),
                    "the dead close option must not come back under the new section name");
        }

        @Test
        @DisplayName("the shipped file has a header, since that is all a rewrite can keep")
        void headerIsPresent() {
            String header = shippedConfig().options().header();
            Assertions.assertNotNull(header, "config.yml has no header block");
            Assertions.assertFalse(header.isBlank(), "config.yml has an empty header block");
        }
    }

    @Nested
    @DisplayName("compact constructor clamping")
    class Clamping {

        @ParameterizedTest
        @ValueSource(ints = {0, -1, -12000, Integer.MIN_VALUE})
        @DisplayName("a non-positive reminder period is clamped to the default")
        void nonPositiveReminderTicksClamped(int ticks) {
            Assertions.assertEquals(DeportationSettings.DEFAULT_REMINDER_TICKS,
                    settings(ticks).reminderTicks());
        }

        @Test
        @DisplayName("a positive reminder period is kept as written")
        void positiveReminderTicksKept() {
            Assertions.assertEquals(1, settings(1).reminderTicks());
        }

        @Test
        @DisplayName("a blank or missing group falls back to the default")
        void blankGroupClamped() {
            DeportationSettings blank = new DeportationSettings(100, "   ", List.of(), List.of(),
                    List.of(), null, DeportationSettings.Restrictions.allEnabled());
            Assertions.assertEquals(DeportationSettings.DEFAULT_GROUP, blank.deportationGroup());
        }

        @Test
        @DisplayName("null lists and restrictions are replaced, never propagated")
        void nullsReplaced() {
            DeportationSettings nulls =
                    new DeportationSettings(100, null, null, null, null, null, null);
            Assertions.assertEquals(List.of(), nulls.allowedCommands());
            Assertions.assertEquals(List.of(), nulls.deportCommands());
            Assertions.assertEquals(List.of(), nulls.undeportCommands());
            Assertions.assertEquals(DeportationSettings.Restrictions.allEnabled(),
                    nulls.restrictions());
        }

        @Test
        @DisplayName("command lists are defensively copied")
        void listsAreCopied() {
            List<String> mutable = new ArrayList<>(List.of("/history"));
            DeportationSettings copied = new DeportationSettings(100, "deported", mutable,
                    List.of(), List.of(), null, DeportationSettings.Restrictions.allEnabled());
            mutable.add("/op");
            Assertions.assertEquals(List.of("/history"), copied.allowedCommands());
        }

        @Test
        @DisplayName("defaults() agrees with every DEFAULT_ constant")
        void defaultsAgreeWithConstants() {
            DeportationSettings defaults = DeportationSettings.defaults();
            Assertions.assertEquals(DeportationSettings.DEFAULT_REMINDER_TICKS,
                    defaults.reminderTicks());
            Assertions.assertEquals(DeportationSettings.DEFAULT_GROUP, defaults.deportationGroup());
            Assertions.assertEquals(DeportationSettings.Restrictions.allEnabled(),
                    defaults.restrictions());
            Assertions.assertNull(defaults.joinLocation());
        }
    }

    @Nested
    @DisplayName("a missing or partial restrictions section still restricts")
    class RestrictionDefaults {

        /**
         * Reads through the whole {@link DeportationSettings} record, which is the only path
         * production uses. Asking the node for a {@code Restrictions} directly would short-circuit
         * in Configurate for an absent node and never reach the serializer at all.
         */
        private static DeportationSettings.Restrictions read(String yaml) {
            try {
                ConfigurationNode node = YamlConfigurationLoader.builder()
                        .nodeStyle(NodeStyle.BLOCK)
                        .defaultOptions(options -> options.serializers(builder -> builder
                                .register(DeportationSettings.JoinLocation.class,
                                        new DeportationSettings.JoinLocation.Serializer(
                                                java.util.logging.Logger.getLogger("test")))
                                .register(DeportationSettings.Restrictions.class,
                                        new DeportationSettings.Restrictions.Serializer())))
                        .buildAndLoadString(yaml);
                DeportationSettings loaded = node.get(DeportationSettings.class);
                Assertions.assertNotNull(loaded);
                return loaded.restrictions();
            } catch (ConfigurateException ex) {
                throw new AssertionError(ex);
            }
        }

        @Test
        @DisplayName("an absent section enables everything")
        void absentSectionIsAllEnabled() {
            // Configurate's object mapper fills absent booleans with false, which would have turned
            // a deleted section into "nothing is restricted". The hand-written serializer is the
            // only thing standing between an operator's stray keystroke and an unrestricted
            // deported player, so this is pinned.
            Assertions.assertEquals(DeportationSettings.Restrictions.allEnabled(),
                    read("reminder-ticks: 6000\n"));
        }

        @Test
        @DisplayName("an empty section enables everything")
        void emptySectionIsAllEnabled() {
            Assertions.assertEquals(DeportationSettings.Restrictions.allEnabled(),
                    read("restrictions: {}\n"));
        }

        @Test
        @DisplayName("a partial section leaves the unlisted toggles enabled")
        void partialSectionKeepsTheRestEnabled() {
            DeportationSettings.Restrictions partial =
                    read("restrictions:\n  damage-immunity: false\n  chat: false\n");
            Assertions.assertFalse(partial.damageImmunity());
            Assertions.assertFalse(partial.chat());
            Assertions.assertTrue(partial.blockBreak());
            Assertions.assertTrue(partial.commands());
            Assertions.assertTrue(partial.bookEditing());
        }
    }

    @Nested
    @DisplayName("deport-join-location")
    class JoinLocationMapping {

        private static DeportationSettings read(String yaml) {
            try {
                ConfigurationNode node = YamlConfigurationLoader.builder()
                        .nodeStyle(NodeStyle.BLOCK)
                        .defaultOptions(options -> options.serializers(builder -> builder
                                .register(DeportationSettings.JoinLocation.class,
                                        new DeportationSettings.JoinLocation.Serializer(
                                                java.util.logging.Logger.getLogger("test")))
                                .register(DeportationSettings.Restrictions.class,
                                        new DeportationSettings.Restrictions.Serializer())))
                        .buildAndLoadString(yaml);
                DeportationSettings loaded = node.get(DeportationSettings.class);
                Assertions.assertNotNull(loaded);
                return loaded;
            } catch (ConfigurateException ex) {
                throw new AssertionError(ex);
            }
        }

        @Test
        @DisplayName("enabled: false deserializes to null")
        void disabledIsNull() {
            Assertions.assertNull(read("""
                    deport-join-location:
                      enabled: false
                      world: "prison"
                    """).joinLocation());
        }

        @Test
        @DisplayName("enabled: true reads every coordinate")
        void enabledReadsCoordinates() {
            DeportationSettings.JoinLocation location = read("""
                    deport-join-location:
                      enabled: true
                      world: "prison"
                      x: 1.5
                      y: 70.0
                      z: -2.5
                      yaw: 90.0
                      pitch: -10.0
                    """).joinLocation();
            Assertions.assertNotNull(location);
            Assertions.assertEquals("prison", location.world());
            Assertions.assertEquals(1.5, location.x());
            Assertions.assertEquals(70.0, location.y());
            Assertions.assertEquals(-2.5, location.z());
            Assertions.assertEquals(90.0f, location.yaw());
            Assertions.assertEquals(-10.0f, location.pitch());
        }

        @Test
        @DisplayName("enabled with a blank world disables the feature instead of failing the load")
        void blankWorldDisablesRatherThanThrows() {
            DeportationSettings loaded = read("""
                    deport-join-location:
                      enabled: true
                      world: ""
                    deportation-group: "quarantine"
                    """);
            Assertions.assertNull(loaded.joinLocation());
            Assertions.assertEquals("quarantine", loaded.deportationGroup(),
                    "one bad sub-key must not discard the rest of the config");
        }

        @Test
        @DisplayName("a blank world is rejected when constructed directly")
        void blankWorldRejectedDirectly() {
            Assertions.assertThrows(IllegalArgumentException.class,
                    () -> new DeportationSettings.JoinLocation("  ", 0, 0, 0, 0, 0));
        }
    }
}
