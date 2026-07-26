package net.minecraftcitiesnetwork.deportation.localisation;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.ParsingException;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.minecraftcitiesnetwork.deportation.util.DurationFormatter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.ConfigurationNode;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Holds the raw MiniMessage templates loaded from {@code language.yml} and renders them to
 * {@link Component}s.
 *
 * <p>Paper's {@code CommandSender} is already an Adventure {@code Audience}, so the call-site idiom
 * is simply:
 * <pre>{@code
 * sender.sendMessage(messages.messageFor(MessageKeys.PLAYER_DEPORTED,
 *         MessageContainer.value("player", target.getName()),
 *         MessageContainer.value("reason", reason)));
 * }</pre>
 *
 * <h2>Security rule: never {@code Placeholder.parsed}</h2>
 * <strong>Every runtime value substituted into a message MUST go through
 * {@link Placeholder#unparsed(String, String)}.</strong> {@code Placeholder.parsed} re-parses its
 * value as MiniMessage markup, which turns any operator- or staff-supplied string into executable
 * markup. That is not theoretical here: deport reasons are written by anyone holding
 * {@code deportation.deport}, are persisted to the database, and are re-rendered to <em>other</em>
 * staff by {@code /checkdeport}, the staff broadcast and the action bar. A reason containing
 * {@code <click:run_command:'/op evil'>} rendered with {@code parsed} would run that command as the
 * <em>clicking</em> administrator - a stored privilege-escalation injection.
 *
 * <p>When a slot genuinely needs formatting, build a {@link Component} and inject it with
 * {@link Placeholder#component(String, net.kyori.adventure.text.ComponentLike)} - typically another
 * message from this container:
 * <pre>{@code
 * messages.messageFor(MessageKeys.PLAYER_DEPORTED,
 *         MessageContainer.value("player", name),
 *         MessageContainer.markup("time", messages.messageFor(MessageKeys.TIME_PERMANENT)));
 * }</pre>
 * A {@code Component} is already-structured data: nothing inside it is re-parsed, so a hostile
 * string cannot become a tag.
 *
 * <p>To make the safe thing the easy thing, prefer the {@link #value(String, String)} /
 * {@link #markup(String, Component)} factories on this class over calling {@code Placeholder}
 * directly. A call site that uses them never needs to import {@code Placeholder} at all, so any
 * reintroduction of {@code Placeholder.parsed} shows up in review as a new, unexplained import.
 *
 * <p>Do not add a "render this arbitrary string as MiniMessage" helper (realty's
 * {@code deserializeRaw} + {@code raw.replace(...)} pair) - that is the same vulnerability class
 * with extra steps.
 *
 * <p>Thread safety: the backing map is a {@link ConcurrentHashMap}. Messages are read from async
 * database callbacks and rewritten wholesale on config reload, and reload never leaves the map
 * observably empty.
 */
public final class MessageContainer {

    private final Map<String, String> rawMessages = new ConcurrentHashMap<>();

    /**
     * A {@link TagResolver} that substitutes a literal, never-parsed value into {@code <name>}.
     * This is the correct choice for player names, reasons, durations, ids, error text - anything
     * that did not come out of {@code language.yml}.
     */
    public static @NotNull TagResolver value(@NotNull String name, @NotNull String value) {
        return Placeholder.unparsed(name, value);
    }


    /**
     * A {@link TagResolver} that substitutes an already-built {@link Component} into {@code <name>}.
     * This is the <em>only</em> sanctioned way to get formatting into a slot: the component is
     * inserted as structured data and is never re-parsed as markup.
     */
    public static @NotNull TagResolver markup(@NotNull String name, @NotNull Component component) {
        return Placeholder.component(name, component);
    }

    /**
     * Renders the message for {@code key}.
     *
     * <p>Never throws. An unknown key, or a template the operator has broken, renders as
     * {@code Component.text(key)} - visibly wrong in game, which is what you want from a
     * localisation miss rather than a stack trace on the main thread.
     */
    public @NotNull Component messageFor(@NotNull String key, @NotNull TagResolver... resolvers) {
        String raw = this.rawMessages.get(key);
        if (raw == null) {
            return Component.text(key);
        }
        try {
            return MiniMessage.miniMessage().deserialize(raw, resolvers);
        } catch (ParsingException ex) {
            // A malformed operator-edited template. Fail the same visible way a missing key does.
            return Component.text(key);
        }
    }

    /**
     * The raw MiniMessage template for {@code key}, or {@code key} itself when absent.
     *
     * <p>Do <strong>not</strong> concatenate or {@code String.replace} runtime values into the
     * result and re-deserialize it - use {@link #messageFor} with {@link #value(String, String)}.
     */
    public @NotNull String rawFor(@NotNull String key) {
        return this.rawMessages.getOrDefault(key, key);
    }

    /**
     * Renders a release time as the {@code <time>} / {@code <remaining>} slot of a message.
     *
     * <p>The one place that decides between "permanent", "expired" and a formatted duration, so the
     * command feedback, the player's own notification and the action bar cannot disagree about the
     * same deportation. Inject the result with {@link #markup(String, Component)}.
     *
     * @param releaseAt when the deportation ends, or {@code null} for permanent
     * @param now       the instant to measure against
     */
    public @NotNull Component remaining(@Nullable Instant releaseAt, @NotNull Instant now) {
        if (releaseAt == null) {
            return messageFor(MessageKeys.TIME_PERMANENT);
        }
        Duration left = Duration.between(now, releaseAt);
        if (left.isZero() || left.isNegative()) {
            return messageFor(MessageKeys.TIME_EXPIRED);
        }
        return Component.text(DurationFormatter.format(left));
    }

    /**
     * Replaces the message set with the contents of {@code root}, a loaded {@code language.yml}.
     *
     * <p>The node tree is flattened to dotted keys, so a nested section reads as
     * {@code section.child} and {@code MessageKeys} can stay a flat list of constants. List values
     * are joined with newlines so a multi-line message can be written as a yml list - the behaviour
     * ported from realty's {@code MessageContainer}.
     *
     * <p>Keys that disappeared from the file are dropped, but the map is never cleared first: a
     * reader on another thread always sees either the old or the new value for a key, never nothing.
     *
     * <p>Never throws. A structurally odd node (a list of maps, say) is skipped rather than failing
     * the reload, and the affected key then renders as its own name in game.
     */
    public void load(@NotNull ConfigurationNode root) {
        Map<String, String> loaded = new HashMap<>();
        flatten("", root, loaded);
        this.rawMessages.putAll(loaded);
        this.rawMessages.keySet().retainAll(loaded.keySet());
    }

    private static void flatten(@NotNull String path, @NotNull ConfigurationNode node,
                                @NotNull Map<String, String> target) {
        if (!path.isEmpty() && !node.empty()) {
            if (node.isList()) {
                String joined = joinLines(node);
                if (!joined.isEmpty()) {
                    target.put(path, joined);
                }
            } else if (!node.isMap()) {
                String raw = node.getString();
                if (raw != null) {
                    target.put(path, raw);
                }
            }
        }
        for (Map.Entry<Object, ? extends ConfigurationNode> child : node.childrenMap().entrySet()) {
            String key = String.valueOf(child.getKey());
            flatten(path.isEmpty() ? key : path + '.' + key, child.getValue(), target);
        }
    }

    /**
     * Joins a yml list into one multi-line template.
     *
     * <p>Iterates the child nodes rather than calling {@code getList(String.class, ...)} so that a
     * list element which is not a scalar is skipped instead of throwing a checked
     * {@code SerializationException} out of a reload.
     */
    private static @NotNull String joinLines(@NotNull ConfigurationNode node) {
        StringBuilder joined = new StringBuilder();
        for (ConfigurationNode element : node.childrenList()) {
            String line = element.getString();
            if (line == null || line.isBlank()) {
                continue;
            }
            if (!joined.isEmpty()) {
                joined.append('\n');
            }
            joined.append(line);
        }
        return joined.toString();
    }
}
