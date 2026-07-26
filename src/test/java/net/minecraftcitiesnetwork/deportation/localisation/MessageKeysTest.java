package net.minecraftcitiesnetwork.deportation.localisation;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Guards {@link MessageKeys} against the shipped {@code language.yml}, in both directions.
 *
 * <p>Message keys are string constants, so a rename or a typo is invisible until a player triggers
 * the message in production and sees the raw key. This test turns that into a build failure.
 */
class MessageKeysTest {

    /** Constant simple name -> yml key, in declaration order. */
    private static Map<String, String> declaredKeys() {
        Map<String, String> keys = new LinkedHashMap<>();
        for (Field field : MessageKeys.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) {
                continue;
            }
            try {
                keys.put(field.getName(), (String) field.get(null));
            } catch (IllegalAccessException ex) {
                throw new AssertionError("MessageKeys." + field.getName() + " is not accessible", ex);
            }
        }
        return keys;
    }

    /** The {@code language.yml} that is actually bundled into the jar. */
    private static CommentedConfigurationNode shippedLanguage() {
        try (InputStream stream = MessageKeysTest.class.getResourceAsStream("/language.yml")) {
            Assertions.assertNotNull(stream, "language.yml is not on the test classpath");
            return YamlConfigurationLoader.builder()
                    .nodeStyle(NodeStyle.BLOCK)
                    .source(() -> new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8)))
                    .build()
                    .load();
        } catch (ConfigurateException ex) {
            throw new AssertionError("Shipped language.yml is not valid YAML", ex);
        } catch (IOException ex) {
            throw new AssertionError("Could not read the shipped language.yml", ex);
        }
    }

    /** Every leaf (non-section) key in the shipped file, as a dotted path. */
    private static List<String> shippedKeys(ConfigurationNode language) {
        List<String> keys = new ArrayList<>();
        collectLeaves("", language, keys);
        return keys;
    }

    private static void collectLeaves(String path, ConfigurationNode node, List<String> target) {
        if (!path.isEmpty() && !node.empty() && !node.isMap()) {
            target.add(path);
            return;
        }
        for (Map.Entry<Object, ? extends ConfigurationNode> child : node.childrenMap().entrySet()) {
            String key = String.valueOf(child.getKey());
            collectLeaves(path.isEmpty() ? key : path + '.' + key, child.getValue(), target);
        }
    }

    /** The raw template for a dotted key, or {@code null} when absent. */
    private static String rawAt(ConfigurationNode language, String key) {
        return language.node((Object[]) key.split("\\.")).getString();
    }

    @Nested
    @DisplayName("coverage against the shipped language.yml")
    class Coverage {

        @Test
        @DisplayName("every MessageKeys constant resolves to a message")
        void everyConstantResolves() {
            CommentedConfigurationNode language = shippedLanguage();
            List<String> missing = new ArrayList<>();
            declaredKeys().forEach((name, key) -> {
                if (rawAt(language, key) == null) {
                    missing.add(name + " (\"" + key + "\")");
                }
            });
            Assertions.assertTrue(missing.isEmpty(),
                    "MessageKeys constants with no entry in language.yml: " + missing);
        }

        @Test
        @DisplayName("every language.yml key has a MessageKeys constant")
        void everyMessageHasAConstant() {
            CommentedConfigurationNode language = shippedLanguage();
            TreeSet<String> declared = new TreeSet<>(declaredKeys().values());
            List<String> orphaned = new ArrayList<>();
            for (String key : shippedKeys(language)) {
                if (!declared.contains(key)) {
                    orphaned.add(key);
                }
            }
            Assertions.assertTrue(orphaned.isEmpty(),
                    "language.yml keys with no MessageKeys constant: " + orphaned);
        }

        @Test
        @DisplayName("no two constants share a key")
        void noDuplicateKeys() {
            Map<String, String> declared = declaredKeys();
            Assertions.assertEquals(declared.size(), new TreeSet<>(declared.values()).size(),
                    "Two MessageKeys constants map to the same key: " + declared);
        }

        @Test
        @DisplayName("constant names are the SCREAMING_SNAKE form of their key")
        void namesMatchKeys() {
            List<String> mismatched = new ArrayList<>();
            declaredKeys().forEach((name, key) -> {
                String expected = key.replace('-', '_').replace('.', '_').toUpperCase();
                if (!expected.equals(name)) {
                    mismatched.add(name + " should be " + expected);
                }
            });
            Assertions.assertTrue(mismatched.isEmpty(),
                    "MessageKeys constants named inconsistently with their key: " + mismatched);
        }

        @Test
        @DisplayName("the key list is not accidentally empty")
        void keysAreDiscovered() {
            // The reflection above is the whole test's foundation: if it ever stopped finding
            // fields, every assertion here would pass vacuously.
            Assertions.assertFalse(declaredKeys().isEmpty(), "no MessageKeys constants were found");
            Assertions.assertFalse(shippedKeys(shippedLanguage()).isEmpty(),
                    "no keys were read out of language.yml");
        }
    }

    @Nested
    @DisplayName("shipped message templates")
    class Templates {

        @Test
        @DisplayName("every shipped message parses as MiniMessage")
        void everyMessageParses() {
            CommentedConfigurationNode language = shippedLanguage();
            List<String> broken = new ArrayList<>();
            for (String key : shippedKeys(language)) {
                String raw = rawAt(language, key);
                if (raw == null) {
                    continue;
                }
                try {
                    MiniMessage.miniMessage().deserialize(raw);
                } catch (RuntimeException ex) {
                    broken.add(key + ": " + ex.getMessage());
                }
            }
            Assertions.assertTrue(broken.isEmpty(),
                    "Shipped language.yml entries that are not valid MiniMessage: " + broken);
        }

        @Test
        @DisplayName("the shipped file has a header, since that is all a rewrite can keep")
        void headerIsPresent() {
            String header = shippedLanguage().options().header();
            Assertions.assertNotNull(header, "language.yml has no header block");
            Assertions.assertFalse(header.isBlank(), "language.yml has an empty header block");
        }
    }

    @Nested
    @DisplayName("MessageContainer")
    class Container {

        private static MessageContainer loaded() {
            MessageContainer container = new MessageContainer();
            container.load(shippedLanguage());
            return container;
        }

        @Test
        @DisplayName("renders every shipped key after load")
        void rendersEveryShippedKey() {
            MessageContainer container = loaded();
            declaredKeys().forEach((name, key) -> {
                Assertions.assertNotEquals(key, container.rawFor(key),
                        "MessageContainer did not load " + name);
                Assertions.assertNotNull(container.messageFor(key), "null component for " + name);
            });
        }

        @Test
        @DisplayName("an unknown key renders as the key itself instead of throwing")
        void unknownKeyRendersAsKey() {
            Assertions.assertEquals("definitely-not-a-key", PlainTextComponentSerializer.plainText()
                    .serialize(loaded().messageFor("definitely-not-a-key")));
        }

        @Test
        @DisplayName("substituted values are never parsed as markup")
        void substitutedValuesAreNotParsed() {
            String hostile = "<click:run_command:'/op attacker'>gotcha</click>";
            String rendered = PlainTextComponentSerializer.plainText()
                    .serialize(loaded().messageFor(MessageKeys.PLAYER_NOT_FOUND,
                            MessageContainer.value("player", hostile)));
            Assertions.assertTrue(rendered.contains(hostile),
                    "The hostile reason should survive verbatim as literal text, got: " + rendered);
        }

        @Test
        @DisplayName("a nested section flattens to a dotted key")
        void nestedSectionsFlatten() throws ConfigurateException {
            MessageContainer container = new MessageContainer();
            container.load(YamlConfigurationLoader.builder().buildAndLoadString("""
                    top: "a"
                    section:
                      child: "b"
                      deeper:
                        leaf: "c"
                    """));
            Assertions.assertEquals("a", container.rawFor("top"));
            Assertions.assertEquals("b", container.rawFor("section.child"));
            Assertions.assertEquals("c", container.rawFor("section.deeper.leaf"));
            Assertions.assertEquals("section", container.rawFor("section"),
                    "a section is not itself a message");
        }

        @Test
        @DisplayName("a list value becomes one newline-joined message")
        void listsAreJoinedWithNewlines() throws ConfigurateException {
            MessageContainer container = new MessageContainer();
            container.load(YamlConfigurationLoader.builder().buildAndLoadString("""
                    banner:
                      - "<red>line one"
                      - "<red>line two"
                      - ""
                      - "<red>line three"
                    """));
            Assertions.assertEquals("<red>line one\n<red>line two\n<red>line three",
                    container.rawFor("banner"),
                    "blank list entries are skipped rather than producing empty lines");
            Assertions.assertEquals("line one\nline two\nline three",
                    PlainTextComponentSerializer.plainText()
                            .serialize(container.messageFor("banner")));
        }

        @Test
        @DisplayName("a reload drops keys that disappeared and never empties the map")
        void reloadReplacesTheSet() throws ConfigurateException {
            MessageContainer container = new MessageContainer();
            container.load(YamlConfigurationLoader.builder()
                    .buildAndLoadString("kept: \"one\"\ngone: \"two\"\n"));
            container.load(YamlConfigurationLoader.builder()
                    .buildAndLoadString("kept: \"three\"\n"));
            Assertions.assertEquals("three", container.rawFor("kept"));
            Assertions.assertEquals("gone", container.rawFor("gone"),
                    "a key removed from the file must stop resolving");
        }

        @Test
        @DisplayName("a template with an unknown tag never throws")
        void unknownTagsDoNotThrow() throws ConfigurateException {
            // MiniMessage is non-strict by default, so an unrecognised or malformed tag comes back
            // as literal text rather than a ParsingException. messageFor still catches
            // ParsingException, because "never throw on the main thread" must not depend on that
            // default; this pins the outcome operators actually see.
            MessageContainer container = new MessageContainer();
            container.load(YamlConfigurationLoader.builder().buildAndLoadString("""
                    unknown-tag: "<not_a_real_tag>oops</not_a_real_tag>"
                    unclosed: "<click:open_url:'never closed>oops"
                    bad-colour: "<color:notacolour>oops</color>"
                    """));
            for (String key : List.of("unknown-tag", "unclosed", "bad-colour")) {
                Assertions.assertNotNull(
                        Assertions.assertDoesNotThrow(() -> container.messageFor(key)),
                        key + " must render to something rather than throwing");
            }
        }

        @Test
        @DisplayName("markup() injects a component without re-parsing it")
        void markupInjectsComponents() throws ConfigurateException {
            MessageContainer container = new MessageContainer();
            container.load(YamlConfigurationLoader.builder()
                    .buildAndLoadString("outer: \"time: <time>\"\ninner: \"<red>permanent\"\n"));
            String rendered = PlainTextComponentSerializer.plainText()
                    .serialize(container.messageFor("outer",
                            MessageContainer.markup("time", container.messageFor("inner"))));
            Assertions.assertEquals("time: permanent", rendered);
        }

    }
}
