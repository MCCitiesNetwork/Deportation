package com.minecraftcitiesnetwork.deportation.localisation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import com.minecraftcitiesnetwork.deportation.config.ConfigLeaves;
import com.minecraftcitiesnetwork.deportation.duration.DurationFormatter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.ConfigurationNode;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The MiniMessage templates of {@code language.yml}, rendered to {@link Component}s.
 *
 * <p>Runtime text goes in through {@link #value}, which inserts it literally, and a finished {@link Component}
 * through {@link #markup}. Never {@code Placeholder.parsed}, and never a way to render an arbitrary string: a
 * deportation reason is typed by staff, stored, and shown to other staff, so a
 * {@code <click:run_command:...>} in it would run as whoever clicks it.
 *
 * <p>Thread-safe: messages are rendered off the main thread and replaced by a reload.
 */
public final class MessageContainer {

    private volatile Map<String, String> rawMessages = Map.of();

    /** Inserts text literally into {@code <name>}: names, reasons, durations, anything not from the file. */
    public static @NotNull TagResolver value(@NotNull String name, @NotNull String value) {
        return Placeholder.unparsed(name, value);
    }

    /** Inserts a finished component into {@code <name>}, which is how formatting gets into a slot. */
    public static @NotNull TagResolver markup(@NotNull String name, @NotNull Component component) {
        return Placeholder.component(name, component);
    }

    /**
     * Renders the message for {@code key}. Never throws: an unknown key or a broken template renders as the key
     * itself, so it is visibly wrong in game.
     */
    public @NotNull Component messageFor(@NotNull String key, @NotNull TagResolver... resolvers) {
        String raw = this.rawMessages.get(key);
        if (raw == null) {
            return Component.text(key);
        }
        try {
            return MiniMessage.miniMessage().deserialize(raw, resolvers);
        } catch (ParsingException ex) {
            return Component.text(key);
        }
    }

    /**
     * What is left until a release time, for {@link #markup}. The one place that decides between permanent,
     * expired and a duration, so no two messages disagree about the same deportation.
     *
     * @param releaseAt {@code null} for permanent
     */
    public @NotNull Component remaining(@Nullable Instant releaseAt, @NotNull Instant now) {
        if (releaseAt == null) {
            return duration(null);
        }
        Duration left = Duration.between(now, releaseAt);
        if (left.isZero() || left.isNegative()) {
            return messageFor(MessageKeys.TIME_EXPIRED);
        }
        return duration(left);
    }

    /** A length of time, for {@link #markup}. @param duration {@code null} for permanent */
    public @NotNull Component duration(@Nullable Duration duration) {
        return duration == null
                ? messageFor(MessageKeys.TIME_PERMANENT)
                : Component.text(DurationFormatter.format(duration));
    }

    /**
     * Replaces the messages with those of a loaded {@code language.yml}. Nested sections become dotted keys and a
     * list becomes one message with a line per entry. Anything else is skipped rather than failing the load.
     */
    public void load(@NotNull ConfigurationNode root) {
        Map<String, String> loaded = new HashMap<>();
        ConfigLeaves.of(root).forEach((key, node) -> {
            String raw = node.isList() ? joinLines(node) : node.getString();
            if (raw != null && !raw.isEmpty()) {
                loaded.put(key, raw);
            }
        });
        this.rawMessages = Map.copyOf(loaded);
    }

    /** Reads the child nodes one by one, because {@code getList} throws on an entry that is not a scalar. */
    private static @NotNull String joinLines(@NotNull ConfigurationNode node) {
        return node.childrenList().stream()
                .map(ConfigurationNode::getString)
                .filter(line -> line != null && !line.isBlank())
                .collect(Collectors.joining("\n"));
    }
}
