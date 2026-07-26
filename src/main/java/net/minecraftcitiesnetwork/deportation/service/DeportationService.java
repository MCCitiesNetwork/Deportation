package net.minecraftcitiesnetwork.deportation.service;

import net.kyori.adventure.text.Component;
import net.minecraftcitiesnetwork.deportation.commands.CommandTargets;
import net.minecraftcitiesnetwork.deportation.concurrent.ExecutorState;
import net.minecraftcitiesnetwork.deportation.concurrent.KeyedSerializer;
import net.minecraftcitiesnetwork.deportation.config.ConfigManager;
import net.minecraftcitiesnetwork.deportation.data.DeportationHistoryEntry;
import net.minecraftcitiesnetwork.deportation.data.DeportationRepository;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.data.HistoryEventType;
import net.minecraftcitiesnetwork.deportation.event.PlayerDeportedEvent;
import net.minecraftcitiesnetwork.deportation.event.PlayerUndeportedEvent;
import net.minecraftcitiesnetwork.deportation.libertybans.LibertyBansIntegration;
import net.minecraftcitiesnetwork.deportation.libertybans.LibertyBansIntegration.Actor;
import net.minecraftcitiesnetwork.deportation.libertybans.LibertyBansIntegration.MuteResult;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.luckperms.LuckPermsIntegration;
import net.minecraftcitiesnetwork.deportation.luckperms.LuckPermsIntegration.GroupResult;
import net.minecraftcitiesnetwork.deportation.util.DurationFormatter;
import net.minecraftcitiesnetwork.deportation.util.PlayerVisibility;
import net.minecraftcitiesnetwork.deportation.util.Throwables;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The single place a deportation is created, amended or released.
 *
 * <p>Commands, listeners and tasks call this class and never the repository. Everything that used
 * to be duplicated across three commands, three tasks and a listener lives here exactly once.
 *
 * <h2>Per-player ordered writes</h2>
 * Every mutation for one player is queued behind the previous one by {@link KeyedSerializer},
 * keyed on player UUID. Mutations for different players stay
 * fully concurrent. This is what removes the original corruption: {@code /deport} on an
 * already-deported player used to issue an independent {@code DELETE} and {@code INSERT} as two
 * separate asynchronous Bukkit tasks, so if the delete landed second the player was silently
 * un-deported while still muted and still inside the LuckPerms group. There is no delete at all on
 * the deport path now — {@link DeportationRepository#saveWithHistory} upserts, so amending a
 * deportation is one transaction.
 *
 * <h2>Database first, cache second — never the other way round</h2>
 * Each stage writes the row, verifies the write returned, and only then mutates {@link #cache}. A
 * thrown {@link SQLException} propagates to the tail handler and becomes
 * {@link DeportResult.Error} / {@link UndeportResult.Error}. The previous implementation updated
 * the cache inside the database {@code try} block and caught-and-logged the exception, so a failed
 * write reported success to staff, applied the mute and the permission group, and fired its event
 * while the cache stayed empty — meaning every in-game restriction silently did nothing.
 *
 * <h2>Every transition is audited</h2>
 * There is no way to change state here without writing a history row, because the repository offers
 * none: {@code saveWithHistory} and {@code deleteWithHistory} take the {@link HistoryEventType} and
 * the acting operator as mandatory parameters and write both halves in one transaction. The mapping
 * is fixed in one place each: {@link HistoryEventType#DEPORT} for a new deportation,
 * {@link HistoryEventType#AMEND} for an update, {@link HistoryEventType#UNDEPORT} for
 * {@link UndeportCause.Manual}, and {@link HistoryEventType#EXPIRE} for {@link UndeportCause.Expired}.
 * The operator travels on the cause, so an expiry has none by construction.
 *
 * <h2>Amending never moves the creation date</h2>
 * {@code saveWithHistory}'s upsert deliberately omits {@code created_at} on the update branch, so
 * the database keeps the date of the original deportation. {@link #performDeport} therefore carries
 * the previous record's {@link DeportedPlayer#createdAt()} forward instead of stamping
 * {@code Instant.now()}; stamping a fresh value would leave the cache holding a date the database
 * does not have, and the two would disagree until the next restart.
 *
 * <h2>Ended mutes are never silent</h2>
 * {@link LibertyBansIntegration#applyDeportationMute} ends any pre-existing active mute on the
 * victim before enacting the deportation mute — an explicit owner decision. Whenever it reports
 * ended ids, this class logs them at {@link Level#WARNING} naming the acting operator and puts them
 * in the {@code warning} of {@link DeportResult.Success} / {@link DeportResult.Updated} so the staff
 * member who ran the command is told. {@link MuteResult.EndedWithoutMute} — mutes destroyed and no
 * replacement created — still lets the deportation proceed, with
 * {@code libertyBansPunishmentId == null} and a mandatory warning. Undeporting does not restore an
 * ended mute; see {@code LibertyBansIntegration}'s class javadoc for why.
 *
 * <h2>Threading</h2>
 * All blocking JDBC work runs on {@link ExecutorState#dbExec()}. Anything that touches Bukkit —
 * dispatching configured commands, adjusting visibility, firing events — runs on
 * {@link ExecutorState#mainThreadExec()}, and every database read a main-thread stage needs is
 * hoisted in front of the hop so that stage performs no I/O at all.
 *
 * <p>The futures returned by {@link #deport}, {@link #undeport} and {@link #history}
 * <strong>always complete on the server main thread</strong> and <strong>never complete
 * exceptionally</strong>: failures arrive as {@code Error} results (or, for {@code history}, as an
 * empty list plus a logged {@code SEVERE}). Callers can therefore use plain {@code thenAccept} and
 * touch Bukkit inside it.
 */
public final class DeportationService {

    /** How long to wait before the single permitted retry of a transient LuckPerms failure. */
    private static final long GROUP_RETRY_SECONDS = 1L;

    /** Token substituted with the target's name in {@code deport-commands}/{@code undeport-commands}. */
    private static final String PLAYER_TOKEN = "%player%";

    /** How the console is described in a log line that names the acting operator. */
    private static final String CONSOLE_OPERATOR = "the console";

    /**
     * Needed only for {@link Player#hidePlayer(org.bukkit.plugin.Plugin, Player)} /
     * {@link Player#showPlayer(org.bukkit.plugin.Plugin, Player)}, which are keyed by the hiding
     * plugin: the same instance must perform the hide and the later show or the hide is never
     * lifted.
     */
    private final Plugin plugin;

    private final DeportationRepository repository;
    private final ExecutorState executors;
    private final ConfigManager configManager;
    private final LibertyBansIntegration libertyBans;
    private final LuckPermsIntegration luckPerms;
    private final Logger logger;

    /** The authoritative in-memory view of {@code deported_players}, written only after the DB. */
    private final ConcurrentMap<UUID, DeportedPlayer> cache = new ConcurrentHashMap<>();

    /**
     * Serialises every mutation per player, so the database, LibertyBans and LuckPerms phases of
     * two operations for the same player can never interleave. Different players stay concurrent.
     */
    private final KeyedSerializer<UUID> serializer = new KeyedSerializer<>();

    /**
     * @param plugin        the owning plugin; used as the hiding plugin for the invisibility effect
     * @param repository    all SQL, called only from {@link ExecutorState#dbExec()}
     * @param executors     the plugin's main-thread and database executors
     * @param configManager read at the point of use, so a config reload takes effect immediately
     * @param libertyBans   records each deportation as a mute
     * @param luckPerms     moves deported players in and out of the deportation group
     * @param logger        the plugin logger
     */
    public DeportationService(@NotNull Plugin plugin,
                              @NotNull DeportationRepository repository,
                              @NotNull ExecutorState executors,
                              @NotNull ConfigManager configManager,
                              @NotNull LibertyBansIntegration libertyBans,
                              @NotNull LuckPermsIntegration luckPerms,
                              @NotNull Logger logger) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.executors = Objects.requireNonNull(executors, "executors");
        this.configManager = Objects.requireNonNull(configManager, "configManager");
        this.libertyBans = Objects.requireNonNull(libertyBans, "libertyBans");
        this.luckPerms = Objects.requireNonNull(luckPerms, "luckPerms");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    // ----------------------------------------------------------------------------------------
    // Cache lifecycle
    // ----------------------------------------------------------------------------------------

    /**
     * Loads every stored deportation into the cache. Blocking; call it once during
     * {@code onEnable}, immediately after {@link DeportationRepository#initialize}, so the plugin
     * either starts with a correct cache or refuses to start.
     *
     * @return how many records were loaded
     * @throws SQLException if the read fails; the caller is expected to disable the plugin
     */
    public int loadCache() throws SQLException {
        List<DeportedPlayer> records = this.repository.loadAll();
        Map<UUID, DeportedPlayer> loaded = new HashMap<>();
        for (DeportedPlayer record : records) {
            loaded.put(record.uuid(), record);
        }
        // Never clear first: a reader on another thread must always see either the old or the new
        // value for a player, never a hole.
        this.cache.putAll(loaded);
        this.cache.keySet().retainAll(loaded.keySet());
        return loaded.size();
    }

    /** @return {@code true} if this player currently has a deportation record */
    public boolean isDeported(@NotNull UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return this.cache.containsKey(uuid);
    }

    /** @return this player's deportation record, or {@code null} if they are not deported */
    public @Nullable DeportedPlayer get(@NotNull UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return this.cache.get(uuid);
    }

    /**
     * @return an immutable snapshot of every deportation. A snapshot rather than a live view so a
     *         task can iterate it off the main thread while deportations are being written.
     */
    /**
     * The uuids of every deported player, as a live unmodifiable view.
     *
     * <p>For callers that only need membership - notably the join handler, which hides deported
     * players from an arriving viewer. Iterating this (usually 0-10 entries, most of them offline)
     * beats iterating the online player list, which costs one lookup per slot to discover that
     * nobody is deported.
     */
    public @NotNull Set<UUID> deportedUuids() {
        return Collections.unmodifiableSet(this.cache.keySet());
    }

    public @NotNull Collection<DeportedPlayer> all() {
        return List.copyOf(this.cache.values());
    }

    // ----------------------------------------------------------------------------------------
    // History
    // ----------------------------------------------------------------------------------------

    /**
     * Reads a player's audit history, newest first.
     *
     * <p>Deliberately <em>not</em> queued behind {@link #serializer}: this is a read, and making it
     * wait on a slow write would stall a staff member's {@code /checkdeport} for no benefit. It may
     * therefore observe the state either just before or just after a concurrent transition, which
     * for a display is fine.
     *
     * <p>Never completes exceptionally and always completes on the main thread. A failed read is
     * logged at {@link Level#SEVERE} and yields an empty list — the same contract
     * {@code LibertyBansIntegration#findDeportedLinkedAlts} already uses, so a broken database
     * degrades one extra section of one command rather than failing the command.
     *
     * @param uuid  the player whose history to read
     * @param limit maximum entries; the repository clamps it up to 1
     * @return the most recent entries, newest first; empty when there are none or the read failed
     */
    public @NotNull CompletableFuture<List<DeportationHistoryEntry>> history(@NotNull UUID uuid,
                                                                            int limit) {
        Objects.requireNonNull(uuid, "uuid");
        return CompletableFuture.supplyAsync(() -> {
            try {
                return this.repository.historyFor(uuid, limit);
            } catch (SQLException ex) {
                throw new CompletionException(ex);
            }
        }, this.executors.dbExec()).handleAsync((entries, ex) -> {
            if (ex != null) {
                this.logger.log(Level.SEVERE,
                        "Failed to read the deportation history for " + uuid, Throwables.unwrap(ex));
                return List.<DeportationHistoryEntry>of();
            }
            return entries;
        }, this.executors.mainThreadExec());
    }

    // ----------------------------------------------------------------------------------------
    // Deport
    // ----------------------------------------------------------------------------------------

    /**
     * Deports a player, or amends their existing deportation.
     *
     * <p>Must be called from the server main thread: the target's name, online state and
     * has-played-before state are all snapshotted up front precisely so no later stage has to touch
     * Bukkit off-thread (notably {@code OfflinePlayer#getName()}, which can block on a Mojang
     * profile lookup).
     *
     * @param actor    who is issuing the deportation; recorded both as the LibertyBans punishment
     *                 operator (so {@code /history} does not attribute every deportation to
     *                 Console) and as the history row's operator
     * @param target   the player to deport
     * @param duration how long the deportation lasts, or {@code null} for permanent
     * @param reason   the staff-supplied reason. Untrusted text from here on.
     * @return a future completing on the main thread with the outcome; never exceptional
     */
    public @NotNull CompletableFuture<DeportResult> deport(@NotNull CommandSender actor,
                                                          @NotNull OfflinePlayer target,
                                                          @Nullable Duration duration,
                                                          @NotNull String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(reason, "reason");

        UUID uuid = target.getUniqueId();
        // One helper for both, so /deport, /undeport and /checkdeport cannot disagree about what a
        // nameless player is called. They used to: this method fell back to the UUID here and to
        // "Unknown" one line later, for the same player.
        String playerName = CommandTargets.displayName(target);
        if (CommandTargets.neverPlayed(target)) {
            return CompletableFuture.completedFuture(new DeportResult.PlayerNotFound(playerName));
        }
        Actor punisher = actorFor(actor);
        return this.serializer.serialize(uuid, () -> performDeport(uuid, playerName, punisher, duration, reason));
    }

    private @NotNull CompletableFuture<DeportResult> performDeport(@NotNull UUID uuid,
                                                                  @NotNull String playerName,
                                                                  @NotNull Actor punisher,
                                                                  @Nullable Duration duration,
                                                                  @NotNull String reason) {
        DeportedPlayer existing = this.cache.get(uuid);
        boolean update = existing != null;
        Instant now = Instant.now();
        Instant releaseAt = duration == null ? null : now.plus(duration);
        // The upsert writes created_at on INSERT only, so on an amend the row keeps the original
        // date. Stamping `now` here would put a value in the cache that the database does not have.
        Instant createdAt = existing != null ? existing.createdAt() : now;
        HistoryEventType event = update ? HistoryEventType.AMEND : HistoryEventType.DEPORT;

        // Collected as the chain progresses and joined into DeportResult#warning. Safe without
        // synchronisation: consecutive stages of a CompletableFuture chain happen-before each other.
        List<String> warnings = new ArrayList<>(2);
        // Tracks whether a mute was created *by this operation*, which pre-existing mutes it
        // destroyed, and whether the row was committed, so a failed database write neither leaves an
        // orphaned LibertyBans mute behind nor loses the record of what was revoked.
        MuteBookkeeping bookkeeping = new MuteBookkeeping();

        return muteStage(uuid, punisher, reason, releaseAt, existing, bookkeeping)
                .thenApplyAsync(outcome -> {
                    if (outcome.warning() != null) {
                        warnings.add(outcome.warning());
                    }
                    DeportedPlayer record = new DeportedPlayer(uuid, playerName, reason, releaseAt,
                            outcome.punishmentId(), createdAt);
                    persist(record, event, punisher.uuid());
                    bookkeeping.committed = true;
                    return record;
                }, this.executors.dbExec())
                .thenCompose(record -> applyGroup(uuid, true)
                        .thenApply(groupWarning -> {
                            if (groupWarning != null) {
                                warnings.add(groupWarning);
                            }
                            return record;
                        }))
                .handleAsync((record, ex) -> {
                    if (ex != null) {
                        return deportFailure(uuid, ex, bookkeeping);
                    }
                    // Main thread from here: no I/O, only Bukkit.
                    runConfiguredCommands(this.configManager.settings().deportCommands(),
                            record.playerName());
                    updateVisibility(uuid, true);
                    Bukkit.getPluginManager().callEvent(new PlayerDeportedEvent(record, update));
                    String warning = warnings.isEmpty() ? null : String.join(" ", warnings);
                    return update
                            ? (DeportResult) new DeportResult.Updated(record, warning)
                            : new DeportResult.Success(record, warning);
                }, this.executors.mainThreadExec());
    }

    /**
     * Creates or amends the LibertyBans mute that records this deportation.
     *
     * <p>An existing deportation is <em>amended in place</em> through
     * {@link LibertyBansIntegration#updateDeportationMute}, which ends nothing and cannot report
     * ended ids. Only the create path can destroy another moderator's mute, and only when it does
     * so does a warning appear.
     */
    private @NotNull CompletableFuture<MuteOutcome> muteStage(@NotNull UUID uuid,
                                                              @NotNull Actor punisher,
                                                              @NotNull String reason,
                                                              @Nullable Instant releaseAt,
                                                              @Nullable DeportedPlayer existing,
                                                              @NotNull MuteBookkeeping bookkeeping) {
        Long existingId = existing == null ? null : existing.libertyBansPunishmentId();
        if (existingId == null) {
            // Nothing stored, so there is no punishment of ours for the ending pass to skip.
            return createMute(uuid, punisher, reason, releaseAt, null, bookkeeping);
        }
        long punishmentId = existingId;
        return this.libertyBans.updateDeportationMute(uuid, punishmentId, reason, releaseAt)
                .thenCompose(result -> switch (result) {
                    case MuteResult.Success success ->
                            completed(new MuteOutcome(success.punishmentId(), null));
                    case MuteResult.NotFound notFound -> {
                        // The stored mute was undone, expunged or expired outside this plugin.
                        // Recording a fresh one keeps the audit trail honest. The stale id is still
                        // handed across as "ours": if it turns out to be active after all, the
                        // ending pass must leave it alone rather than report our own mute to staff
                        // as one we revoked.
                        this.logger.info("Deportation mute " + notFound.punishmentId() + " for " + uuid
                                + " is no longer active; creating a replacement.");
                        yield createMute(uuid, punisher, reason, releaseAt,
                                notFound.punishmentId(), bookkeeping);
                    }
                    // Keep the stored ID on failure: the mute is still out there, and nulling the
                    // ID would orphan it beyond this plugin's reach.
                    case MuteResult.Error error ->
                            completed(new MuteOutcome(punishmentId,
                                    "LibertyBans could not update mute #" + punishmentId + ": "
                                            + error.message()));
                    case MuteResult.EndedWithoutMute ended -> {
                        // Documented as unreachable for an update — editing a mute in place ends
                        // nothing. Handled anyway, and handled by reporting the ids rather than by
                        // swallowing them: if this ever does happen, somebody's mute is gone.
                        recordEndedMutes(uuid, punisher, ended.endedMuteIds(), bookkeeping);
                        yield completed(new MuteOutcome(punishmentId,
                                endedMutesWarning(ended.endedMuteIds())
                                        + " Mute #" + punishmentId + " could not be updated either: "
                                        + ended.message()));
                    }
                });
    }

    private @NotNull CompletableFuture<MuteOutcome> createMute(@NotNull UUID uuid,
                                                               @NotNull Actor punisher,
                                                               @NotNull String reason,
                                                               @Nullable Instant releaseAt,
                                                               @Nullable Long ownedPunishmentId,
                                                               @NotNull MuteBookkeeping bookkeeping) {
        return this.libertyBans
                .applyDeportationMute(uuid, punisher, reason, releaseAt, ownedPunishmentId)
                .thenApply(result -> switch (result) {
                    case MuteResult.Success success -> {
                        bookkeeping.createdMuteId = success.punishmentId();
                        if (!success.endedExistingMutes()) {
                            yield new MuteOutcome(success.punishmentId(), null);
                        }
                        recordEndedMutes(uuid, punisher, success.endedMuteIds(), bookkeeping);
                        yield new MuteOutcome(success.punishmentId(),
                                endedMutesWarning(success.endedMuteIds()));
                    }
                    case MuteResult.EndedWithoutMute ended -> {
                        // The worst outcome: somebody's mute is gone and nothing replaced it. The
                        // deportation still proceeds - the restrictions in this plugin do not depend
                        // on the mute - but the warning is mandatory, not conditional.
                        recordEndedMutes(uuid, punisher, ended.endedMuteIds(), bookkeeping);
                        yield new MuteOutcome(null, endedMutesWarning(ended.endedMuteIds())
                                + " The replacement deportation mute could NOT be created ("
                                + ended.message() + "), so this deportation is not recorded as a "
                                + "mute at all and the player is not muted by LibertyBans.");
                    }
                    case MuteResult.NotFound notFound ->
                            // Documented as unreachable when creating; kept for exhaustiveness.
                            new MuteOutcome(null, "LibertyBans could not find punishment #"
                                    + notFound.punishmentId() + ", so the deportation was not recorded "
                                    + "as a mute.");
                    case MuteResult.Error error ->
                            new MuteOutcome(null, "LibertyBans could not record the deportation mute: "
                                    + error.message());
                });
    }

    /**
     * Logs the audit line for a destructive action and remembers the ids for
     * {@link #deportFailure}.
     *
     * <p>{@link Level#WARNING}, and naming the acting operator, because this revoked a punishment
     * this plugin did not issue on behalf of a specific staff member. A revocation of another
     * moderator's mute must never be silent in the log, whatever happens to the command output.
     */
    private void recordEndedMutes(@NotNull UUID victim,
                                  @NotNull Actor punisher,
                                  @NotNull List<Long> endedMuteIds,
                                  @NotNull MuteBookkeeping bookkeeping) {
        if (endedMuteIds.isEmpty()) {
            return;
        }
        bookkeeping.endedMuteIds = List.copyOf(endedMuteIds);
        this.logger.warning("Deporting " + victim + " on behalf of " + describe(punisher)
                + " ended " + endedMuteIds.size() + " pre-existing LibertyBans mute(s) "
                + formatIds(endedMuteIds) + " that this plugin did not issue. They remain in "
                + "/history as undone punishments, but they are no longer enforced and undeporting "
                + "will not restore them.");
    }

    /** The staff-facing half of {@link #recordEndedMutes}; ends up in {@code DeportResult#warning}. */
    private static @NotNull String endedMutesWarning(@NotNull List<Long> endedMuteIds) {
        return "Enacting the deportation mute ended " + endedMuteIds.size()
                + " pre-existing LibertyBans mute(s) " + formatIds(endedMuteIds)
                + " on this player. They are still in /history but are no longer enforced, and "
                + "undeporting will not bring them back - re-issue them yourself if they are still "
                + "wanted.";
    }

    private static @NotNull String formatIds(@NotNull List<Long> ids) {
        StringJoiner joiner = new StringJoiner(", ");
        for (Long id : ids) {
            joiner.add("#" + id);
        }
        return joiner.toString();
    }

    /** @return how to name the acting operator in a log line */
    private static @NotNull String describe(@NotNull Actor actor) {
        UUID uuid = actor.uuid();
        return uuid == null ? CONSOLE_OPERATOR : uuid.toString();
    }

    /**
     * @param sender the command sender issuing a transition
     * @return the LibertyBans operator, whose {@code uuid()} doubles as the history row's operator:
     *         the acting staff member, or {@code null} for the console
     */
    private static @NotNull Actor actorFor(@NotNull CommandSender sender) {
        return sender instanceof Player player ? Actor.player(player.getUniqueId()) : Actor.console();
    }

    // ----------------------------------------------------------------------------------------
    // Undeport
    // ----------------------------------------------------------------------------------------

    /**
     * Releases a deportation, whatever ended it.
     *
     * <p>One implementation of all six release steps — close the LibertyBans mute, remove the
     * LuckPerms group, run the configured {@code undeport-commands}, restore visibility, fire
     * {@link PlayerUndeportedEvent} and (through the notification listener that event drives) tell
     * the player. Previously each caller did its own subset and the subsets had drifted: the
     * join-expiry path did none of it beyond deleting the row.
     *
     * <p>Player-facing messaging is deliberately absent here; it belongs to
     * {@code DeportationNotificationListener}, which observes the event.
     *
     * <p>The history operator comes from the cause, so an expiry cannot be attributed to whoever
     * happened to trigger it — {@link UndeportCause.Expired} has no operator to give.
     *
     * @param uuid  the player to release
     * @param cause why the deportation ended, and who ended it
     * @return a future completing on the main thread with the outcome; never exceptional
     */
    public @NotNull CompletableFuture<UndeportResult> undeport(@NotNull UUID uuid,
                                                              @NotNull UndeportCause cause) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(cause, "cause");
        return this.serializer.serialize(uuid, () -> performUndeport(uuid, cause));
    }

    private @NotNull CompletableFuture<UndeportResult> performUndeport(@NotNull UUID uuid,
                                                                      @NotNull UndeportCause cause) {
        DeportedPlayer previous = this.cache.get(uuid);
        if (previous == null) {
            // Either they were never deported, or an earlier release for this player has already
            // run to completion ahead of us in the queue. Either way there is nothing left to do,
            // and repeating the work is what used to double up events and group removals.
            return onMainThread(new UndeportResult.NotDeported());
        }
        if (!cause.manual() && !previous.isExpired(Instant.now())) {
            this.logger.fine("Skipping " + cause.label() + " for " + uuid
                    + ": the deportation was extended or re-issued while the expiry was queued.");
            return onMainThread(new UndeportResult.NotDeported());
        }

        HistoryEventType event = cause.manual() ? HistoryEventType.UNDEPORT : HistoryEventType.EXPIRE;
        UUID operator = cause.operator();

        return CompletableFuture
                .runAsync(() -> unpersist(previous, event, operator), this.executors.dbExec())
                // Overlapped deliberately. Neither depends on the other: endMute reads only the
                // stored punishment id, applyGroup only the uuid and the configured group, and both
                // run after the row is already gone, so neither can fail the release. Running them
                // in sequence cost a LibertyBans round trip plus a LuckPerms user load of pure
                // latency on every release. (The deport path is serialised on purpose - see
                // performDeport - because the mute id is persisted and the rollback covers the mute
                // but not the group.)
                .thenCompose(ignored -> CompletableFuture.allOf(
                        endMute(previous), applyGroup(uuid, false)))
                .handleAsync((ignored, ex) -> {
                    if (ex != null) {
                        return undeportFailure(uuid, ex);
                    }
                    // Main thread from here: no I/O, only Bukkit.
                    // One line per release, whatever triggered it. The three release paths used to
                    // log inconsistently - the expiry sweep at INFO, expiry-on-join not at all - so
                    // an automatic release could leave no trace. Logged here because this is the
                    // only place all three converge.
                    this.logger.info("Released " + previous.playerName() + " (" + uuid + "): " + cause.label());
                    runConfiguredCommands(this.configManager.settings().undeportCommands(),
                            previous.playerName());
                    updateVisibility(uuid, false);
                    Bukkit.getPluginManager().callEvent(new PlayerUndeportedEvent(previous, cause));
                    return (UndeportResult) new UndeportResult.Success(previous);
                }, this.executors.mainThreadExec());
    }

    /**
     * Closes out the LibertyBans mute, if this deportation had one.
     *
     * <p>A failure here is logged, not propagated: the row is already gone, so the player is
     * released either way and failing the whole release would be worse than a stale mute entry.
     *
     * <p>This does not, and must not, re-enact a mute that
     * {@link LibertyBansIntegration#applyDeportationMute} ended when the deportation started — see
     * that class's javadoc for why re-enacting one would fabricate history.
     */
    private @NotNull CompletableFuture<Void> endMute(@NotNull DeportedPlayer record) {
        Long punishmentId = record.libertyBansPunishmentId();
        if (punishmentId == null) {
            return CompletableFuture.completedFuture(null);
        }
        return this.libertyBans.endDeportationMute(record.uuid(), punishmentId)
                .thenAccept(result -> {
                    switch (result) {
                        case MuteResult.Success success -> this.logger.fine("Closed deportation mute #"
                                + success.punishmentId() + " for " + record.uuid() + ".");
                        case MuteResult.NotFound notFound -> this.logger.fine("Deportation mute #"
                                + notFound.punishmentId() + " for " + record.uuid()
                                + " was already inactive.");
                        case MuteResult.EndedWithoutMute ended -> this.logger.warning(
                                // Documented as unreachable here: this path ends only our own mute
                                // and creates nothing. Reported rather than ignored, because the
                                // variant means punishments were revoked.
                                "LibertyBans reported ending mute(s) " + formatIds(ended.endedMuteIds())
                                        + " while closing deportation mute #" + punishmentId + " for "
                                        + record.uuid() + ": " + ended.message());
                        case MuteResult.Error error -> this.logger.severe(
                                "Could not close deportation mute #" + punishmentId + " for "
                                        + record.uuid() + ": " + error.message());
                    }
                });
    }

    // ----------------------------------------------------------------------------------------
    // Shared rendering helper
    // ----------------------------------------------------------------------------------------

    /**
     * Renders a release time as the {@code <time>} / {@code <remaining>} slot of a message.
     *
     * <p>The single place that decides between "permanent", "expired" and a formatted duration, so
     * the command feedback, the player's own notification and the action bar cannot disagree. The
     * result is a {@link Component}: inject it with {@code MessageContainer.markup(...)}, which
     * inserts it as structured data. Never build this slot by concatenating MiniMessage tags into a
     * string and re-parsing it.
     *
     * @param messages  the container the {@code time-permanent} / {@code time-expired} fragments
     *                  come from
     * @param releaseAt when the deportation ends, or {@code null} for permanent
     * @param now       the instant to measure against
     */
    public static @NotNull Component remainingComponent(@NotNull MessageContainer messages,
                                                        @Nullable Instant releaseAt,
                                                        @NotNull Instant now) {
        Objects.requireNonNull(messages, "messages");
        Objects.requireNonNull(now, "now");
        if (releaseAt == null) {
            return messages.messageFor(MessageKeys.TIME_PERMANENT);
        }
        Duration remaining = Duration.between(now, releaseAt);
        if (remaining.isZero() || remaining.isNegative()) {
            return messages.messageFor(MessageKeys.TIME_EXPIRED);
        }
        return Component.text(DurationFormatter.format(remaining));
    }

    // ----------------------------------------------------------------------------------------
    // Internals
    // ----------------------------------------------------------------------------------------


    /**
     * Writes the row and its audit entry, then — only if that returned — updates the cache.
     *
     * @param type         {@link HistoryEventType#DEPORT} for a new deportation,
     *                     {@link HistoryEventType#AMEND} for an update
     * @param operatorUuid the acting staff member, or {@code null} for the console
     */
    private void persist(@NotNull DeportedPlayer record,
                         @NotNull HistoryEventType type,
                         @Nullable UUID operatorUuid) {
        try {
            this.repository.saveWithHistory(record, type, operatorUuid);
        } catch (SQLException ex) {
            throw new CompletionException(ex);
        }
        this.cache.put(record.uuid(), record);
    }

    /**
     * Deletes the row, writes its audit entry, then — only if that returned — drops the cache entry.
     *
     * <p>An absent row is not an error: the desired end state is "no record", and it holds. It is
     * however reported, because it means the cache and the database had diverged, and because the
     * repository deliberately writes no history row when there was nothing to delete. The release
     * continues regardless — abandoning it here would leave the LibertyBans mute and the LuckPerms
     * group behind, which is exactly the leak this design exists to prevent.
     *
     * <p>The cache removal is unconditional rather than a two-arg {@code remove(uuid, previous)}: no
     * other write for this UUID can be in flight, because {@link #serializer} put us at the head of
     * that player's queue, and anything queued behind us runs afterwards.
     */
    private void unpersist(@NotNull DeportedPlayer previous,
                           @NotNull HistoryEventType type,
                           @Nullable UUID operatorUuid) {
        boolean deleted;
        try {
            deleted = this.repository.deleteWithHistory(previous, type, operatorUuid);
        } catch (SQLException ex) {
            throw new CompletionException(ex);
        }
        if (!deleted) {
            this.logger.warning("There was no deportation row for " + previous.uuid()
                    + " to delete, so no " + type + " history row was written for it either. The"
                    + " cache and the database had diverged; dropping the cache entry and finishing"
                    + " the release so the mute and the permission group do not leak.");
        }
        this.cache.remove(previous.uuid());
    }

    /**
     * Moves the player in or out of the configured deportation group, retrying once — and only for
     * the outcomes a retry can actually fix.
     *
     * @return operator-facing warning text, or {@code null} when the membership is as intended
     */
    private @NotNull CompletableFuture<@Nullable String> applyGroup(@NotNull UUID uuid, boolean add) {
        String group = this.configManager.settings().deportationGroup();
        return groupCall(uuid, group, add)
                .thenCompose(result -> {
                    if (!isRetryable(result)) {
                        return CompletableFuture.completedFuture(result);
                    }
                    this.logger.warning("LuckPerms group change for " + uuid + " failed ("
                            + result + "); retrying once in " + GROUP_RETRY_SECONDS + "s.");
                    Executor delayed = CompletableFuture.delayedExecutor(GROUP_RETRY_SECONDS,
                            TimeUnit.SECONDS);
                    return CompletableFuture.supplyAsync(() -> (Void) null, delayed)
                            .thenCompose(ignored -> groupCall(uuid, group, add));
                })
                .thenApply(result -> describeGroupResult(result, uuid, group, add));
    }

    private @NotNull CompletableFuture<GroupResult> groupCall(@NotNull UUID uuid,
                                                              @NotNull String group,
                                                              boolean add) {
        return add
                ? this.luckPerms.addToGroup(uuid, group)
                : this.luckPerms.removeFromGroup(uuid, group);
    }

    /**
     * Only a failed user load and an unspecified error are transient. {@code GroupMissing} is an
     * operator misconfiguration that no amount of retrying can fix — the old code retried it after
     * one second anyway, which could never have helped.
     */
    private static boolean isRetryable(@NotNull GroupResult result) {
        return result instanceof GroupResult.UserLoadFailed || result instanceof GroupResult.Error;
    }

    private @Nullable String describeGroupResult(@NotNull GroupResult result,
                                                 @NotNull UUID uuid,
                                                 @NotNull String group,
                                                 boolean add) {
        String action = add ? "add " + uuid + " to" : "remove " + uuid + " from";
        return switch (result) {
            case GroupResult.Success success -> null;
            case GroupResult.GroupMissing missing -> {
                this.logger.severe("LuckPerms group '" + missing.groupName() + "' does not exist, so "
                        + "the deportation group could not be applied to " + uuid
                        + ". Create it with: /lp creategroup " + missing.groupName());
                yield "The LuckPerms group '" + missing.groupName() + "' does not exist, so the "
                        + "deportation permissions were not applied. Create it with "
                        + "/lp creategroup " + missing.groupName() + " and re-run this command.";
            }
            case GroupResult.UserLoadFailed loadFailed -> {
                this.logger.severe("LuckPerms could not load " + loadFailed.uuid()
                        + ", so it could not " + action + " group '" + group + "'.");
                yield "LuckPerms could not load this player's data, so their deportation "
                        + "permissions were not changed. Try again.";
            }
            case GroupResult.Error error -> {
                this.logger.severe("LuckPerms could not " + action + " group '" + group + "': "
                        + error.message());
                yield "LuckPerms could not change this player's deportation permissions: "
                        + error.message();
            }
        };
    }

    /**
     * Runs the configured transition commands from the console. Main thread only.
     *
     * <p>Each command is dispatched inside its own {@code try}: one broken entry in the operator's
     * list must not abort the rest of the transition, which is what would happen if the exception
     * escaped into the future chain after the row had already been written.
     */
    private void runConfiguredCommands(@NotNull List<String> commands, @NotNull String playerName) {
        for (String command : commands) {
            if (command == null || command.isBlank()) {
                continue;
            }
            String resolved = command.replace(PLAYER_TOKEN, playerName);
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), resolved);
            } catch (RuntimeException ex) {
                this.logger.log(Level.SEVERE, "Configured deportation command failed: " + resolved, ex);
            }
        }
    }

    /**
     * Applies or lifts the invisibility effect. Main thread only; does nothing when the player is
     * offline.
     *
     * <p>Driving this from the transition — rather than from the commands, as before — is what makes
     * the release symmetric: {@link PlayerVisibility#showToAll} now runs for all three
     * {@link UndeportCause}s, where previously the expiry paths left the player permanently
     * invisible until they reconnected.
     *
     * <p>{@code hideDeportedFrom} is deliberately <em>not</em> called here: correcting an arriving
     * viewer's view is the join listener's job, not a state transition.
     */
    private void updateVisibility(@NotNull UUID uuid, boolean deported) {
        Player player = Bukkit.getPlayer(uuid);
        if (player == null || !player.isOnline()) {
            return;
        }
        try {
            if (deported) {
                PlayerVisibility.hideFromAll(this.plugin, player);
            } else {
                PlayerVisibility.showToAll(this.plugin, player);
            }
        } catch (RuntimeException ex) {
            this.logger.log(Level.SEVERE, "Failed to update visibility for " + uuid, ex);
        }
    }

    private @NotNull DeportResult deportFailure(@NotNull UUID uuid,
                                                @NotNull Throwable ex,
                                                @NotNull MuteBookkeeping bookkeeping) {
        this.logger.log(Level.SEVERE, "Failed to deport " + uuid, Throwables.unwrap(ex));
        boolean committed = bookkeeping.committed;
        Long created = bookkeeping.createdMuteId;
        if (created != null && !committed) {
            // Nothing was persisted, so the mute this operation just created has no deportation
            // behind it. Close it rather than leaving an orphan in /history.
            this.logger.warning("Rolling back deportation mute #" + created + " for " + uuid
                    + " because the deportation could not be stored.");
            this.libertyBans.endDeportationMute(uuid, created);
        }
        if (!bookkeeping.endedMuteIds.isEmpty() && !committed) {
            // The one thing that cannot be rolled back. Say so loudly rather than let it be
            // reconstructed later from two unrelated log lines.
            this.logger.severe("The deportation of " + uuid + " failed AFTER pre-existing "
                    + "LibertyBans mute(s) " + formatIds(bookkeeping.endedMuteIds)
                    + " had already been ended. Those mutes cannot be restored automatically and "
                    + "the deportation was not stored, so this player is now neither deported nor "
                    + "muted. Re-issue the listed mutes by hand if they are still wanted.");
        }
        return new DeportResult.Error(Throwables.message(ex));
    }

    private @NotNull UndeportResult undeportFailure(@NotNull UUID uuid, @NotNull Throwable ex) {
        this.logger.log(Level.SEVERE, "Failed to undeport " + uuid, Throwables.unwrap(ex));
        return new UndeportResult.Error(Throwables.message(ex));
    }

    private <T> @NotNull CompletableFuture<T> onMainThread(@NotNull T value) {
        return CompletableFuture.supplyAsync(() -> value, this.executors.mainThreadExec());
    }

    private static @NotNull CompletableFuture<MuteOutcome> completed(@NotNull MuteOutcome outcome) {
        return CompletableFuture.completedFuture(outcome);
    }

    /**
     * Outcome of the LibertyBans stage of a deportation.
     *
     * @param punishmentId the ID to persist, or {@code null} when no mute records this deportation
     * @param warning      operator-facing text, or {@code null} when the mute is as intended
     */
    private record MuteOutcome(@Nullable Long punishmentId, @Nullable String warning) {}

    /**
     * Tracks just enough state to undo a mute this operation created, and to report the mutes it
     * destroyed, if the deportation then fails to persist. Mutated from consecutive stages of one
     * chain only.
     */
    private static final class MuteBookkeeping {

        private @Nullable Long createdMuteId;

        /** Pre-existing mutes ended to make room for ours. Never null; replaced, never mutated. */
        private @NotNull List<Long> endedMuteIds = List.of();

        private boolean committed;
    }
}
