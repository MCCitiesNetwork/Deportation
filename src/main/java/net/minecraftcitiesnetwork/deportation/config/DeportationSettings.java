package net.minecraftcitiesnetwork.deportation.config;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.objectmapping.meta.Setting;
import org.spongepowered.configurate.serialize.SerializationException;
import org.spongepowered.configurate.serialize.TypeSerializer;

import java.lang.reflect.Type;
import java.util.List;
import java.util.logging.Logger;

/**
 * An immutable snapshot of {@code config.yml} (everything except the {@code database:} section,
 * which is {@link DatabaseSettings}' concern).
 *
 * <p>Deserialized by Configurate's object mapper straight off the root node: every component is
 * annotated with the {@code config.yml} key it comes from, so the file layout and this record cannot
 * drift silently.
 *
 * <p>Published through an {@link java.util.concurrent.atomic.AtomicReference} by
 * {@link ConfigManager}, so a reload is a single atomic reference swap. Consumers should hold the
 * {@code ConfigManager} (or a {@code Supplier}) and call {@link ConfigManager#settings()} at the
 * point of use rather than caching an instance, otherwise they pin a stale snapshot forever.
 *
 * <p>Every code default is a named constant here and is mirrored <em>exactly</em> by the shipped
 * {@code config.yml}, including in the yml comment text. Before this class the code fell back to
 * {@code 12000} reminder ticks while the shipped yml said {@code 6000}, so the effective default
 * depended on whether the operator had ever touched the file. {@code DeportationSettingsTest} pins
 * both the value and the comment.
 *
 * <h2>Clamping, and why there is no {@code @Required}</h2>
 * Invalid values are clamped in the compact constructor rather than rejected - an operator typo
 * should degrade to sane behaviour, not prevent the plugin from enabling.
 *
 * <p>Configurate's {@code @Required} was considered and deliberately not used. {@code @Required}
 * aborts deserialization of the <em>whole record</em> when one key is missing, which means a single
 * deleted line would discard the operator's entire configuration and fall back to defaults - a
 * strictly worse outcome than clamping the one field. {@code ConfigManager} merges every jar default
 * into the operator's file before reading it, so a missing key is already close to unreachable.
 *
 * <p>Two sub-records ({@link JoinLocation}, {@link Restrictions}) have hand-written
 * {@link TypeSerializer}s instead of relying on the object mapper. That is not decoration: for a
 * record of {@code boolean} components the object mapper fills absent keys with {@code false}, so a
 * missing or partial {@code restrictions:} section would silently deserialize to "every restriction
 * disabled" - the exact opposite of the documented "all default true". The serializers read each key
 * with an explicit default instead.
 */
@ConfigSerializable
public record DeportationSettings(@Setting("reminder-ticks") int reminderTicks,
                                  @Setting("deportation-group") @NotNull String deportationGroup,
                                  @Setting("allowed-commands") @NotNull List<String> allowedCommands,
                                  @Setting("deport-commands") @NotNull List<String> deportCommands,
                                  @Setting("undeport-commands") @NotNull List<String> undeportCommands,
                                  @Setting("deport-join-location") @Nullable JoinLocation joinLocation,
                                  @Setting("restrictions") @NotNull Restrictions restrictions) {

    /**
     * Reminder period in ticks. MUST match {@code reminder-ticks} in the shipped {@code config.yml}
     * and the number quoted in its comment. 6000 ticks = 5 minutes.
     */
    public static final int DEFAULT_REMINDER_TICKS = 6000;

    /** MUST match {@code deportation-group} in the shipped {@code config.yml}. */
    public static final String DEFAULT_GROUP = "deported";

    /** MUST match {@code allowed-commands} in the shipped {@code config.yml}. */
    public static final List<String> DEFAULT_ALLOWED_COMMANDS = List.of("/history", "/register");

    /** MUST match {@code deport-join-location.world} in the shipped {@code config.yml}. */
    public static final String DEFAULT_JOIN_WORLD = "world";

    public DeportationSettings {
        // A period of 0 makes runTaskTimerAsynchronously fire every tick (reminder spam at 20/s);
        // a negative period makes it fire exactly once. Neither can reach the scheduler.
        if (reminderTicks <= 0) {
            reminderTicks = DEFAULT_REMINDER_TICKS;
        }
        if (deportationGroup == null || deportationGroup.isBlank()) {
            deportationGroup = DEFAULT_GROUP;
        }
        allowedCommands = immutableCopy(allowedCommands);
        deportCommands = immutableCopy(deportCommands);
        undeportCommands = immutableCopy(undeportCommands);
        if (restrictions == null) {
            restrictions = Restrictions.allEnabled();
        }
    }

    /**
     * Every shipped default, for the case where the bundled {@code config.yml} cannot be read - a
     * missing resource, or an operator file that does not parse.
     *
     * <p>This must equal what the shipped {@code config.yml} deserializes to, and
     * {@code DeportationSettingsTest} asserts that it does. If they drift, the plugin behaves one way
     * on a normal start and another after a YAML syntax error.
     */
    public static @NotNull DeportationSettings defaults() {
        return new DeportationSettings(DEFAULT_REMINDER_TICKS, DEFAULT_GROUP,
                DEFAULT_ALLOWED_COMMANDS, List.of(), List.of(), null, Restrictions.allEnabled());
    }

    private static @NotNull List<String> immutableCopy(@Nullable List<String> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        return input.stream().filter(entry -> entry != null).toList();
    }

    /**
     * Where deported players are sent on join. {@code null} on {@link DeportationSettings} means the
     * feature is disabled, which is how {@code deport-join-location.enabled: false} is represented -
     * see {@link JoinLocation.Serializer}.
     */
    public record JoinLocation(@NotNull String world, double x, double y, double z,
                               float yaw, float pitch) {

        public JoinLocation {
            if (world == null || world.isBlank()) {
                throw new IllegalArgumentException("world must not be blank");
            }
        }

        /**
         * Resolves this to a live {@link Location}, or {@code null} when the world is not loaded.
         *
         * <p>Deliberately resolved at the point of use, not at config-load time: a multiverse-style
         * world may be loaded after the plugin enables, and holding a {@code World} reference across
         * a world unload leaks it.
         */
        public @Nullable Location toLocation() {
            World target = Bukkit.getWorld(this.world);
            if (target == null) {
                return null;
            }
            return new Location(target, this.x, this.y, this.z, this.yaw, this.pitch);
        }

        /**
         * Maps the {@code deport-join-location:} section, whose {@code enabled} flag has no
         * component on the record, onto {@code null} (disabled) or a populated
         * {@link JoinLocation}.
         *
         * <p>A section that is enabled but has no world is a misconfiguration the plugin can
         * survive, so it warns and disables the feature rather than failing the whole config load -
         * the record's own constructor would otherwise throw.
         */
        static final class Serializer implements TypeSerializer<JoinLocation> {

            private final Logger logger;

            Serializer(@NotNull Logger logger) {
                this.logger = logger;
            }

            @Override
            public @Nullable JoinLocation deserialize(@NotNull Type type,
                                                      @NotNull ConfigurationNode node) {
                if (node.isNull() || !node.node("enabled").getBoolean(false)) {
                    return null;
                }
                String world = node.node("world").getString(DEFAULT_JOIN_WORLD);
                if (world.isBlank()) {
                    this.logger.warning("deport-join-location.enabled is true but no world is set; "
                            + "join teleport disabled.");
                    return null;
                }
                return new JoinLocation(world,
                        node.node("x").getDouble(0.5),
                        node.node("y").getDouble(64.0),
                        node.node("z").getDouble(0.5),
                        (float) node.node("yaw").getDouble(0.0),
                        (float) node.node("pitch").getDouble(0.0));
            }

            @Override
            public void serialize(@NotNull Type type, @Nullable JoinLocation obj,
                                  @NotNull ConfigurationNode node) throws SerializationException {
                if (obj == null) {
                    node.node("enabled").set(false);
                    node.node("world").set(DEFAULT_JOIN_WORLD);
                    return;
                }
                node.node("enabled").set(true);
                node.node("world").set(obj.world());
                node.node("x").set(obj.x());
                node.node("y").set(obj.y());
                node.node("z").set(obj.z());
                node.node("yaw").set(obj.yaw());
                node.node("pitch").set(obj.pitch());
            }
        }
    }

    /**
     * Which restrictions apply to a deported player. One component per kebab-cased key under
     * {@code restrictions:} in {@code config.yml}; all default {@code true}.
     */
    public record Restrictions(boolean damageImmunity, boolean blockBreak, boolean blockPlace,
                               boolean interact, boolean inventory, boolean itemPickup,
                               boolean itemDrop, boolean chat, boolean commands,
                               boolean signEditing, boolean bookEditing) {

        /** The shipped default for every toggle, and the fallback for a missing section. */
        public static @NotNull Restrictions allEnabled() {
            return new Restrictions(true, true, true, true, true, true, true, true, true, true,
                    true);
        }

        /**
         * Reads each toggle with an explicit {@code true} default.
         *
         * <p>Configurate's object mapper would fill an absent {@code boolean} with {@code false},
         * so relying on it would turn a missing or partly-deleted {@code restrictions:} section into
         * "nothing is restricted" - a deported player free to break blocks and talk in chat. Every
         * key defaults to {@code true} here, at the one place it can be stated once.
         */
        static final class Serializer implements TypeSerializer<Restrictions> {

            @Override
            public @NotNull Restrictions deserialize(@NotNull Type type,
                                                     @NotNull ConfigurationNode node) {
                if (node.isNull()) {
                    return allEnabled();
                }
                return new Restrictions(
                        enabled(node, "damage-immunity"),
                        enabled(node, "block-break"),
                        enabled(node, "block-place"),
                        enabled(node, "interact"),
                        enabled(node, "inventory"),
                        enabled(node, "item-pickup"),
                        enabled(node, "item-drop"),
                        enabled(node, "chat"),
                        enabled(node, "commands"),
                        enabled(node, "sign-editing"),
                        enabled(node, "book-editing"));
            }

            private static boolean enabled(@NotNull ConfigurationNode node, @NotNull String key) {
                return node.node(key).getBoolean(true);
            }

            @Override
            public void serialize(@NotNull Type type, @Nullable Restrictions obj,
                                  @NotNull ConfigurationNode node) throws SerializationException {
                Restrictions value = obj == null ? allEnabled() : obj;
                node.node("damage-immunity").set(value.damageImmunity());
                node.node("block-break").set(value.blockBreak());
                node.node("block-place").set(value.blockPlace());
                node.node("interact").set(value.interact());
                node.node("inventory").set(value.inventory());
                node.node("item-pickup").set(value.itemPickup());
                node.node("item-drop").set(value.itemDrop());
                node.node("chat").set(value.chat());
                node.node("commands").set(value.commands());
                node.node("sign-editing").set(value.signEditing());
                node.node("book-editing").set(value.bookEditing());
            }
        }
    }
}
