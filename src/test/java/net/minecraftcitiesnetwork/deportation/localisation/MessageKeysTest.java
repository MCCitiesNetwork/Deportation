package net.minecraftcitiesnetwork.deportation.localisation;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.minecraftcitiesnetwork.deportation.config.ShippedFiles;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
    private static Map<String, String> declaredKeys() throws IllegalAccessException {
        Map<String, String> keys = new LinkedHashMap<>();
        for (Field field : MessageKeys.class.getFields()) {
            keys.put(field.getName(), (String) field.get(null));
        }
        return keys;
    }

    /** The file is flat: a section would be an entry whose value is no text. */
    private static Map<Object, ? extends ConfigurationNode> shipped() {
        return ShippedFiles.load("language.yml").childrenMap();
    }

    @Nested
    @DisplayName("coverage against the shipped language.yml")
    class Coverage {

        @Test
        @DisplayName("the constants and the file name the same messages")
        void constantsMatchTheFile() throws IllegalAccessException {
            Assertions.assertFalse(declaredKeys().isEmpty(), "no MessageKeys constants were found");
            Assertions.assertEquals(new TreeSet<Object>(shipped().keySet()),
                    new TreeSet<Object>(declaredKeys().values()));
        }

        @Test
        @DisplayName("constant names are the SCREAMING_SNAKE form of their key")
        void namesMatchKeys() throws IllegalAccessException {
            declaredKeys().forEach((name, key) ->
                    Assertions.assertEquals(key.replace('-', '_').toUpperCase(Locale.ROOT), name));
        }
    }

    @Nested
    @DisplayName("shipped message templates")
    class Templates {

        @Test
        @DisplayName("every shipped message parses as MiniMessage")
        void everyMessageParses() {
            shipped().forEach((key, message) -> Assertions.assertDoesNotThrow(
                    () -> MiniMessage.miniMessage().deserialize(message.getString()), String.valueOf(key)));
        }
    }

    @Nested
    @DisplayName("MessageContainer")
    class Container {

        private static MessageContainer loaded(String yaml) {
            MessageContainer container = new MessageContainer();
            container.load(ShippedFiles.parse(yaml));
            return container;
        }

        private static String text(MessageContainer container, String key, TagResolver... resolvers) {
            return TestMessages.plain(container.messageFor(key, resolvers));
        }

        @Test
        @DisplayName("an unknown key renders as the key itself instead of throwing")
        void unknownKeyRendersAsKey() {
            Assertions.assertEquals("definitely-not-a-key",
                    text(TestMessages.shipped(), "definitely-not-a-key"));
        }

        @Test
        @DisplayName("substituted values are never parsed as markup")
        void substitutedValuesAreNotParsed() {
            String hostile = "<click:run_command:'/op attacker'>gotcha</click>";
            String rendered = text(TestMessages.shipped(), MessageKeys.PLAYER_NOT_FOUND,
                    MessageContainer.value("player", hostile));
            Assertions.assertTrue(rendered.contains(hostile), rendered);
        }

        @Test
        @DisplayName("a nested section flattens to a dotted key")
        void nestedSectionsFlatten() {
            MessageContainer container = loaded("""
                    top: "a"
                    section:
                      child: "b"
                      deeper:
                        leaf: "c"
                    """);
            Assertions.assertEquals("a", text(container, "top"));
            Assertions.assertEquals("b", text(container, "section.child"));
            Assertions.assertEquals("c", text(container, "section.deeper.leaf"));
            Assertions.assertEquals("section", text(container, "section"), "a section is not itself a message");
        }

        @Test
        @DisplayName("a list becomes one message, without its blank entries")
        void listsAreJoinedWithNewlines() {
            Assertions.assertEquals("line one\nline two\nline three", text(loaded("""
                    banner:
                      - "<red>line one"
                      - "<red>line two"
                      - ""
                      - "<red>line three"
                    """), "banner"));
        }

        @Test
        @DisplayName("a reload drops keys that disappeared")
        void reloadReplacesTheSet() {
            MessageContainer container = loaded("kept: \"one\"\ngone: \"two\"\n");
            container.load(ShippedFiles.parse("kept: \"three\"\n"));
            Assertions.assertEquals("three", text(container, "kept"));
            Assertions.assertEquals("gone", text(container, "gone"));
        }

        @Test
        @DisplayName("a broken template never throws")
        void brokenTemplatesDoNotThrow() {
            MessageContainer container = loaded("""
                    unknown-tag: "<not_a_real_tag>oops</not_a_real_tag>"
                    unclosed: "<click:open_url:'never closed>oops"
                    bad-colour: "<color:notacolour>oops</color>"
                    """);
            for (String key : List.of("unknown-tag", "unclosed", "bad-colour")) {
                Assertions.assertDoesNotThrow(() -> container.messageFor(key), key);
            }
        }

        @Test
        @DisplayName("markup() injects a component without re-parsing it")
        void markupInjectsComponents() {
            MessageContainer container = loaded("outer: \"time: <time>\"\ninner: \"<red>permanent\"\n");
            Assertions.assertEquals("time: permanent",
                    text(container, "outer", MessageContainer.markup("time", container.messageFor("inner"))));
        }

        @Test
        @DisplayName("a release time renders as permanent, expired or what is left")
        void remainingTime() {
            MessageContainer container = TestMessages.shipped();
            Instant now = Instant.EPOCH;
            Assertions.assertEquals(container.messageFor(MessageKeys.TIME_PERMANENT), container.remaining(null, now));
            Assertions.assertEquals(container.messageFor(MessageKeys.TIME_EXPIRED), container.remaining(now, now));
            Assertions.assertEquals("5m", TestMessages.plain(container.remaining(now.plusSeconds(300), now)));
        }
    }
}
