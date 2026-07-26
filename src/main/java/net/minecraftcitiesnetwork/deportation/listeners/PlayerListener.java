package net.minecraftcitiesnetwork.deportation.listeners;

import net.minecraftcitiesnetwork.deportation.config.ConfigManager;
import net.minecraftcitiesnetwork.deportation.config.DeportationSettings;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import net.minecraftcitiesnetwork.deportation.service.UndeportCause;
import net.minecraftcitiesnetwork.deportation.util.PlayerVisibility;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * Enforces the restrictions that apply to a deported player, and maintains the two pieces of
 * per-join state a deportation needs: invisibility and the join teleport.
 *
 * <h2>Every restriction is a config toggle</h2>
 * Each handler below returns immediately unless its component of
 * {@link DeportationSettings.Restrictions} is enabled. Operators turn a restriction off in
 * {@code config.yml} rather than by blanking its message, so the message and the enforcement can
 * never disagree.
 *
 * <h2>Denial messages are rate limited</h2>
 * Several of these events fire many times per second - {@link PlayerInteractEvent} fires once per
 * hand and again for every pressure plate stepped on, {@link EntityPickupItemEvent} fires for every
 * item in a dropped stack, {@link InventoryClickEvent} fires for every click of a drag. An
 * unconditional denial would turn the restriction into a self-inflicted chat flood, so denials go
 * through {@link #deny}, which sends at most one message per player per message key per
 * {@link #DENIAL_COOLDOWN}. The cancellation itself is never rate limited - only the notification.
 *
 * <h2>Threading</h2>
 * All handlers except {@link #onPlayerChat(AsyncChatEvent)} run on the main thread.
 * {@code AsyncChatEvent} fires off the main thread, so everything it touches is thread-safe:
 * the service's deported set, the {@link ConcurrentHashMap}s backing the denial cooldowns, the
 * {@code AtomicReference} inside {@link ConfigManager}, and Adventure's {@code sendMessage}.
 */
public final class PlayerListener implements Listener {

    /**
     * Minimum gap between two identical denial messages to the same player. Long enough that
     * holding a mouse button or walking a corridor of pressure plates produces one message, short
     * enough that a deliberate retry still gets an explanation.
     */
    private static final Duration DENIAL_COOLDOWN = Duration.ofSeconds(3);

    private static final long DENIAL_COOLDOWN_NANOS = DENIAL_COOLDOWN.toNanos();

    private final Plugin plugin;
    private final ConfigManager config;
    private final DeportationService service;
    private final Logger logger;

    /**
     * Last time each player was told off, per message key, in {@link System#nanoTime()} units.
     *
     * <p>Nested by player rather than keyed by a (player, key) pair so that {@link #onPlayerQuit}
     * is a single {@code remove} instead of a scan of every entry in the map. Quit fires for every
     * disconnect, the overwhelming majority by players who never triggered a denial at all, so the
     * scan cost fell entirely on players who cost nothing.
     *
     * <p>Concurrent at both levels because {@code AsyncChatEvent} writes to it off the main thread.
     * The timestamps are {@link AtomicLong}s rather than boxed {@code Long}s so that the hot path -
     * {@code EntityPickupItemEvent} can call {@link #deny} once per item entity in a stack, dozens
     * of times in a single tick - reads and compares without allocating.
     */
    private final Map<UUID, Map<String, AtomicLong>> lastDenial = new ConcurrentHashMap<>();

    /** Guards the "join world is not loaded" warning so it is logged once, not once per join. */
    private final AtomicBoolean loggedMissingJoinWorld = new AtomicBoolean();

    public PlayerListener(@NotNull Plugin plugin, @NotNull ConfigManager config,
                          @NotNull DeportationService service, @NotNull Logger logger) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.config = Objects.requireNonNull(config, "config");
        this.service = Objects.requireNonNull(service, "service");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    // ------------------------------------------------------------------------------------------
    // Session lifecycle
    // ------------------------------------------------------------------------------------------

    /**
     * Runs at {@link EventPriority#MONITOR}: this handler only observes the join, and running last
     * means permission and profile plugins have already finished with the player.
     *
     * <p>Three separate jobs, in this order:
     * <ol>
     *   <li><strong>Fix the joining player's view.</strong> Unconditional - it applies whether or not
     *       the <em>joiner</em> is deported, because the joiner is the one who would otherwise see
     *       already-deported players normally. Doing this only for deported joiners would let the
     *       invisibility decay to nothing as the player list turns over.</li>
     *   <li><strong>Handle a deportation that expired while they were offline</strong> by delegating
     *       to the shared undeport transition, which is the only thing that ends the LibertyBans mute
     *       and removes the LuckPerms group. Merely dropping the cached record here would leave both
     *       in place with no record left for {@code ExpirationTask} to find, leaking them
     *       permanently.</li>
     *   <li><strong>Apply the deportation</strong> - invisibility and the join teleport.</li>
     * </ol>
     *
     * <p>Nothing is written to the database here. The {@code online} column is gone as of schema V3:
     * it mirrored live server state that nothing ever read back, and because only this handler and
     * {@link #onPlayerQuit} wrote it, every row was stranded at {@code true} forever after an
     * unclean shutdown. Liveness is asked of Bukkit at the point of use instead. Do not reintroduce
     * a write here - a join must not queue database work behind a player's deportation chain for
     * bookkeeping nobody consumes.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        PlayerVisibility.hideDeportedFrom(this.plugin, player, this.service.deportedUuids());

        DeportedPlayer record = this.service.get(uuid);
        if (record == null) {
            return;
        }

        if (record.isExpired(Instant.now())) {
            // Fire and forget: the service logs and reports every outcome of the release itself.
            this.service.undeport(uuid, UndeportCause.EXPIRED);
            return;
        }

        PlayerVisibility.hideFromAll(this.plugin, player);
        teleportToJoinLocation(player);
    }

    /**
     * Drops this player's denial cooldowns, which is the only per-session state this listener owns.
     *
     * <p>There is deliberately no database write here either — see {@link #onPlayerJoin}.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        this.lastDenial.remove(event.getPlayer().getUniqueId());
    }

    /**
     * Sends a deported player to {@code deport-join-location}, if the operator configured one.
     *
     * <p>Uses Paper's {@code teleportAsync} so the destination chunks are loaded off the main thread
     * instead of stalling the server during a join, and re-asserts the hide afterwards because a
     * teleport can cause other clients to be sent the player's entity again.
     */
    private void teleportToJoinLocation(@NotNull Player player) {
        DeportationSettings.JoinLocation configured = this.config.settings().joinLocation();
        if (configured == null) {
            return;
        }
        Location destination = configured.toLocation();
        if (destination == null) {
            if (this.loggedMissingJoinWorld.compareAndSet(false, true)) {
                this.logger.warning("deport-join-location names the world '" + configured.world()
                        + "', which is not loaded. Join teleport skipped; this is logged once.");
            }
            return;
        }
        player.teleportAsync(destination, PlayerTeleportEvent.TeleportCause.PLUGIN)
                .thenAccept(succeeded -> this.plugin.getServer().getScheduler()
                        .runTask(this.plugin, () -> {
                            if (!Boolean.TRUE.equals(succeeded)) {
                                this.logger.warning("Join teleport failed for deported player "
                                        + player.getName());
                                return;
                            }
                            if (player.isOnline()
                                    && this.service.isDeported(player.getUniqueId())) {
                                PlayerVisibility.hideFromAll(this.plugin, player);
                            }
                        }));
    }

    // ------------------------------------------------------------------------------------------
    // Communication restrictions
    // ------------------------------------------------------------------------------------------

    /**
     * Restriction toggle: {@code chat}.
     *
     * <p>{@code AsyncChatEvent} is the only chat event Paper fires, so this one handler covers all
     * chat. Whether cancelling it also suppresses a DiscordSRV relay is <strong>unverified</strong>
     * and needs an in-game check against the DiscordSRV build actually deployed. Do not assume it
     * does.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerChat(@NotNull AsyncChatEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().chat());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_CHAT);
        }
    }

    /** Restriction toggle: {@code sign-editing}. A sign is a muted player's easiest megaphone. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignChange(@NotNull SignChangeEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().signEditing());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_EDIT_SIGNS);
        }
    }

    /** Restriction toggle: {@code book-editing}. Covers both writing and signing a book. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerEditBook(@NotNull PlayerEditBookEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().bookEditing());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_EDIT_BOOKS);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Commands
    // ------------------------------------------------------------------------------------------

    /**
     * Restriction toggle: {@code commands}. Default-deny against {@code allowed-commands}.
     *
     * <p>Does not use {@link #enforce}: the allow list has to be consulted after the deported check
     * and before the cancellation, so that parsing the command line is paid for only by deported
     * players and an allowed command is left entirely untouched.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerCommand(@NotNull PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!restrictions().commands() || !isDeported(player)) {
            return;
        }
        if (isAllowedCommand(event.getMessage())) {
            return;
        }
        event.setCancelled(true);
        deny(player, MessageKeys.CANNOT_USE_COMMANDS);
    }

    /**
     * Whether {@code message} (a raw {@code /command args...} line) is on the allow list.
     *
     * <p>Matches the <em>first token only</em>, exactly, case-insensitively, after stripping any
     * {@code namespace:} prefix, and denies anything unmatched. Exact matching is the load-bearing
     * part, and a prefix test is not a substitute for it: {@code startsWith} would let an entry of
     * {@code history} also allow {@code /historyclear} and {@code /historywipe}, and would make a
     * blank entry allow <em>every</em> command. Stripping the namespace is equally load-bearing,
     * because {@code /minecraft:me} must not slip past an entry of {@code me}. Blank entries are
     * skipped.
     */
    private boolean isAllowedCommand(@NotNull String message) {
        String executed = commandName(message);
        if (executed.isEmpty()) {
            return false;
        }
        List<String> allowed = this.config.settings().allowedCommands();
        for (String entry : allowed) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            if (commandName(entry).equals(executed)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Reduces a command line or an allow-list entry to its bare, comparable command name:
     * leading {@code /} removed, cut at the first whitespace, {@code namespace:} prefix removed,
     * lowercased with {@link Locale#ROOT} so the result does not depend on the server's locale
     * (Turkish {@code I} being the classic trap).
     */
    private static @NotNull String commandName(@NotNull String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        int space = indexOfWhitespace(trimmed);
        if (space >= 0) {
            trimmed = trimmed.substring(0, space);
        }
        int colon = trimmed.indexOf(':');
        if (colon >= 0) {
            trimmed = trimmed.substring(colon + 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static int indexOfWhitespace(@NotNull String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return index;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------------------------------
    // World interaction
    // ------------------------------------------------------------------------------------------

    /** Restriction toggle: {@code block-break}. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(@NotNull BlockBreakEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().blockBreak());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_BREAK_BLOCKS);
        }
    }

    /** Restriction toggle: {@code block-place}. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(@NotNull BlockPlaceEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().blockPlace());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_PLACE_BLOCKS);
        }
    }

    /**
     * Restriction toggle: {@code interact}.
     *
     * <p>Two deliberate deviations from the shape the other handlers share:
     *
     * <ul>
     *   <li><strong>The off-hand pass is skipped.</strong> A single right click fires this event once
     *       per hand, so handling both would deny the same click twice and send the message twice.
     *       Only the main-hand pass is handled; cancelling it cancels the click.</li>
     *   <li><strong>{@link Action#PHYSICAL} is cancelled silently.</strong>
     *       Physical interaction is stepping on a pressure plate or tripwire - the restriction should
     *       still apply (a plate-operated door is an interaction), but the player did not
     *       deliberately do anything, and walking down a corridor of plates should not produce a
     *       single message, let alone one per plate. Note that {@code getHand()} is {@code null} for
     *       {@code PHYSICAL}, which is why the guard excludes {@code OFF_HAND} rather than requiring
     *       {@code HAND}: requiring {@code HAND} would let physical interaction through entirely.</li>
     * </ul>
     *
     * <p>{@code ignoreCancelled} is deliberately left {@code false} here, unlike the other
     * restriction handlers: CraftBukkit fires {@code PlayerInteractEvent} pre-cancelled in several
     * ordinary situations (adventure mode, clicking a block the player cannot use), and honouring
     * that would silently disable the restriction in those cases.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerInteract(@NotNull PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            return;
        }
        Player denied = enforce(event, event.getPlayer(), restrictions().interact());
        if (denied != null && event.getAction() != Action.PHYSICAL) {
            deny(denied, MessageKeys.CANNOT_INTERACT);
        }
    }

    /**
     * Restriction toggle: {@code interact}. Right-clicking villagers, armour stands, boats, etc.
     *
     * <p>Skips the off-hand pass for the same reason as {@link #onPlayerInteract}.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteractEntity(@NotNull PlayerInteractEntityEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            return;
        }
        Player denied = enforce(event, event.getPlayer(), restrictions().interact());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_INTERACT);
        }
    }

    /**
     * Restriction toggle: {@code interact}, in its "deported players cannot attack" sense.
     *
     * <p>{@code interact} is the single toggle covering block interaction, entity interaction,
     * attacks and vehicles; there is no separate {@code pvp} toggle in
     * {@link DeportationSettings.Restrictions}.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageByEntity(@NotNull EntityDamageByEntityEvent event) {
        Player denied = enforce(event, event.getDamager(), restrictions().interact());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_INTERACT);
        }
    }

    /** Restriction toggle: {@code interact}. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleEnter(@NotNull VehicleEnterEvent event) {
        Player denied = enforce(event, event.getEntered(), restrictions().interact());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_INTERACT);
        }
    }

    /** Restriction toggle: {@code interact}. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleDamage(@NotNull VehicleDamageEvent event) {
        Player denied = enforce(event, event.getAttacker(), restrictions().interact());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_INTERACT);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Inventory and items
    // ------------------------------------------------------------------------------------------

    /**
     * Restriction toggle: {@code inventory}. Reports {@code cannot-use-inventory} rather than the
     * generic {@code cannot-interact}.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(@NotNull InventoryOpenEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().inventory());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_USE_INVENTORY);
        }
    }

    /**
     * Restriction toggle: {@code inventory}.
     *
     * <p>Both this and {@link #onInventoryOpen} are needed. {@link InventoryOpenEvent} does not fire
     * for the player's own inventory or the 2x2 crafting grid, which the client opens locally, so
     * without this handler a deported player could still craft and re-arrange their gear. It fires
     * once per click of a drag, hence the rate-limited denial.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        Player denied = enforce(event, event.getWhoClicked(), restrictions().inventory());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_USE_INVENTORY);
        }
    }

    /**
     * Restriction toggle: {@code item-pickup}. Fires once per item entity, so the denial relies on
     * the cooldown to stay bearable.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerPickupItem(@NotNull EntityPickupItemEvent event) {
        Player denied = enforce(event, event.getEntity(), restrictions().itemPickup());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_PICKUP_ITEMS);
        }
    }

    /**
     * Restriction toggle: {@code item-drop}. Dropping named or written items at another player's
     * feet is a chat channel; with pickup already blocked, allowing drops would also be a one-way
     * item leak out of a deported inventory.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDropItem(@NotNull PlayerDropItemEvent event) {
        Player denied = enforce(event, event.getPlayer(), restrictions().itemDrop());
        if (denied != null) {
            deny(denied, MessageKeys.CANNOT_DROP_ITEMS);
        }
    }

    // ------------------------------------------------------------------------------------------
    // Damage
    // ------------------------------------------------------------------------------------------

    /**
     * Restriction toggle: {@code damage-immunity}.
     *
     * <p>The one restriction that cancels silently: damage is not an action the player chose to
     * take, so there is nothing to explain to them.
     *
     * <p>It is a toggle rather than unconditional because immunity combines badly with the
     * invisibility feature: a player who is invisible, unkillable by any source including void,
     * fall, drowning, lava and suffocation, and free to walk anywhere is an ideal scout. It defaults
     * to {@code true} only to preserve the plugin's historical behaviour; {@code config.yml}
     * documents the trade-off so turning it off is an informed operator decision.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(@NotNull EntityDamageEvent event) {
        enforce(event, event.getEntity(), restrictions().damageImmunity());
    }

    // ------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------

    /**
     * The live restriction snapshot. Read at the point of use, never cached in a field, so a
     * {@code /reload} of the config takes effect immediately instead of pinning the snapshot that
     * happened to be current when this listener was constructed.
     */
    private @NotNull DeportationSettings.Restrictions restrictions() {
        return this.config.settings().restrictions();
    }

    private boolean isDeported(@NotNull Player player) {
        return this.service.isDeported(player.getUniqueId());
    }

    /**
     * The shape almost every restriction handler shares: cancel {@code event} if the restriction is
     * enabled and {@code who} is a deported player.
     *
     * <p>{@code who} is typed as {@link Entity} so that the handlers whose event exposes a bare
     * entity - the damager, the vehicle's occupant, the clicker - do not each repeat the same
     * {@code instanceof} extraction.
     *
     * <p>The caller passes the toggle already evaluated, which keeps it first: it is a plain field
     * read, so testing it before the deported-set lookup means a disabled restriction costs nothing
     * beyond the event dispatch.
     *
     * @param event   the event to cancel
     * @param who     the entity that acted, which need not be a player
     * @param enabled the restriction's config toggle
     * @return the deported player the restriction applied to, so the caller can {@link #deny} them,
     *         or {@code null} if the restriction did not apply and the event was left alone
     */
    private @Nullable Player enforce(@NotNull Cancellable event, @Nullable Entity who,
                                     boolean enabled) {
        if (!enabled || !(who instanceof Player player) || !isDeported(player)) {
            return null;
        }
        event.setCancelled(true);
        return player;
    }

    /**
     * Tells {@code player} why an action was blocked, at most once per {@link #DENIAL_COOLDOWN} for
     * this combination of player and message.
     */
    private void deny(@NotNull Player player, @NotNull String messageKey) {
        if (!shouldSendDenial(player.getUniqueId(), messageKey)) {
            return;
        }
        player.sendMessage(this.config.messages().messageFor(messageKey));
    }

    /**
     * Claims the right to send one denial, advancing the window if it is granted.
     *
     * <p>A fixed window, not a sliding one: the timestamp moves only when a message is actually
     * sent. Refreshing it on every suppressed event would mean a player holding a button down was
     * never told anything at all, instead of being told every {@link #DENIAL_COOLDOWN}.
     *
     * <p>The compare-and-set makes the claim exclusive, so two threads racing on the same
     * (player, key) pair produce one message rather than two.
     */
    private boolean shouldSendDenial(@NotNull UUID uuid, @NotNull String messageKey) {
        long now = System.nanoTime();
        Map<String, AtomicLong> perKey =
                this.lastDenial.computeIfAbsent(uuid, ignored -> new ConcurrentHashMap<>());
        AtomicLong last = perKey.get(messageKey);
        if (last == null) {
            // First denial of this kind: install the window open, at "now", and send.
            last = perKey.putIfAbsent(messageKey, new AtomicLong(now));
            if (last == null) {
                return true;
            }
        }
        long previous = last.get();
        return now - previous >= DENIAL_COOLDOWN_NANOS && last.compareAndSet(previous, now);
    }
}
