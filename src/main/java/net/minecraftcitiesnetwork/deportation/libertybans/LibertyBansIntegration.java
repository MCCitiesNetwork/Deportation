package net.minecraftcitiesnetwork.deportation.libertybans;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.util.Throwables;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.ConsoleOperator;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.Operator;
import space.arim.libertybans.api.PlayerOperator;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.PunishmentType;
import space.arim.libertybans.api.Victim;
import space.arim.libertybans.api.punish.DraftPunishment;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.user.AltAccount;
import space.arim.libertybans.api.user.KnownAccount;
import space.arim.omnibus.Omnibus;
import space.arim.omnibus.OmnibusProvider;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bridges Deportation to LibertyBans.
 *
 * <p>Deportation records each deportation as a LibertyBans {@link PunishmentType#MUTE} so that the
 * deportation appears in {@code /history} and {@code /alts} alongside ordinary staff punishments,
 * and so that the player is genuinely muted while deported. Deportation still applies its own
 * restrictions independently; the mute is the <em>audit trail</em>, and the punishment ID it yields
 * is persisted as {@link DeportedPlayer#libertyBansPunishmentId()}.
 *
 * <h2>Ownership is tracked by ID, never by reason text</h2>
 * Every method that touches an existing punishment addresses it by the stored punishment ID and
 * cross-checks the victim. This class deliberately contains no "does the reason mention
 * deportation?" heuristic: such a test is wrong in both directions — a staff mute reading
 * "appealing his deportation" would be claimed as ours, and a plugin mute whose reason was later
 * edited by staff would be disowned.
 *
 * <h2>Pre-existing mutes are ended, and every ended mute is reported</h2>
 * LibertyBans permits at most one active mute per victim. From
 * {@code DraftSanction#enactPunishment()}: <em>"If the punishment type is a ban or mute, and there
 * is already an active ban or mute for the victim, the future will yield an empty optional."</em>
 * Two concurrent active mutes for one victim therefore cannot exist — this is an API-level
 * constraint, not something this plugin can work around.
 *
 * <p>The deportation mute therefore wins: {@link #applyDeportationMute} ends every pre-existing
 * active mute on the victim and then enacts its own. This is an explicit owner decision, taken with
 * the cost understood — a mute another moderator issued stops being enforced, and undeporting does
 * not bring it back. Two safeguards make that cost visible and bounded rather than silent:
 *
 * <ul>
 *   <li><b>The record survives.</b> Mutes are ended with {@code Punishment#undoPunishment()}, not
 *       expunged. Per the {@code space.arim.libertybans.api.punish} package documentation,
 *       <em>"'Historial' punishments include both those active, those expired, and those undone.
 *       All punishments, regardless of whether they are active, are historical punishments."</em>
 *       The mute stays in {@code /history} with its original operator and reason; only enforcement
 *       stops. Nothing is deleted, and this class never rewrites the reason of a mute it does not
 *       own.</li>
 *   <li><b>The ids come back.</b> Every ended mute's id is returned on
 *       {@link MuteResult.Success#endedMuteIds()} (or
 *       {@link MuteResult.EndedWithoutMute#endedMuteIds()} when the deportation mute could not then
 *       be created). The service layer is required to log these and warn the acting staff member.
 *       Revoking a colleague's mute is defensible; doing it silently is not, and that is precisely
 *       what made an earlier version of this behaviour dangerous.</li>
 * </ul>
 *
 * <h2>Undeporting does not restore an ended mute</h2>
 * This is deliberate, not an oversight. {@link #endDeportationMute} undoes the deportation mute and
 * stops there. Re-enacting somebody else's mute is not reliably possible — its remaining duration is
 * gone once undone, its escalation track and scope are not round-tripped by this integration, and a
 * re-enacted punishment would take a new id and a new start date, so {@code /history} would show a
 * mute the original moderator never issued. Staff are told which ids were ended at deport time and
 * can re-issue deliberately if they still want to.
 *
 * <h2>Threading</h2>
 * Every method returns a future and never touches Bukkit. Callbacks run on LibertyBans' own
 * threads, so nothing here may call blocking Bukkit APIs — notably
 * {@code Bukkit.getOfflinePlayer(uuid).getName()}, which can block on a Mojang profile lookup.
 * That is why {@link #findDeportedLinkedAlts} resolves display names through
 * {@link DeportedPlayer#playerName()} and takes an already-resolved {@link InetAddress}.
 */
public final class LibertyBansIntegration {

    /**
     * Thrown by {@link #initialize()} when LibertyBans is not present. Checked, so a caller cannot
     * accidentally ignore it: {@code paper-plugin.yml} declares LibertyBans a required dependency,
     * so the honest response is to log this and self-disable rather than degrade silently on every
     * subsequent call.
     */
    public static final class UnavailableException extends Exception {

        private static final long serialVersionUID = 1L;

        UnavailableException(@NotNull String message) {
            super(message);
        }

        UnavailableException(@NotNull String message, @NotNull Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Who is enacting a punishment. A distinct type rather than a bare nullable {@code UUID} so the
     * victim UUID cannot accidentally be passed as the operator, and so a caller cannot omit the
     * operator and silently get the console — the bug that made every deportation in
     * {@code /history} look like it had been issued by Console.
     *
     * <p>Map a Bukkit {@code CommandSender} at the call site:
     * {@code sender instanceof Player p ? Actor.player(p.getUniqueId()) : Actor.console()}.
     *
     * @param uuid the acting player's UUID, or {@code null} for genuine console execution
     */
    public record Actor(@Nullable UUID uuid) {

        private static final Actor CONSOLE = new Actor(null);

        /** @return the actor representing genuine console or automated execution */
        public static @NotNull Actor console() {
            return CONSOLE;
        }

        /**
         * @param uuid the acting staff member's UUID
         * @return the actor representing that player
         */
        public static @NotNull Actor player(@NotNull UUID uuid) {
            return new Actor(Objects.requireNonNull(uuid, "uuid"));
        }

        @NotNull Operator toOperator() {
            return this.uuid == null ? ConsoleOperator.INSTANCE : PlayerOperator.of(this.uuid);
        }
    }

    /**
     * Outcome of a mute operation, modelled on the sealed result types in the shared contract so
     * the service layer can report something actionable instead of interpreting a {@code -1}
     * sentinel. Which variants a given method can yield is documented on that method.
     *
     * <p>There is deliberately no "an active mute is in the way, so nothing happened" variant: this
     * class does not refuse a deportation, the deportation mute always wins.
     *
     * <p>Exactly two variants may follow a destructive action, and both carry the evidence:
     * {@link Success} and {@link EndedWithoutMute}. {@link Error} and {@link NotFound} are
     * guaranteed to mean nothing was ended — so a caller that logs the ended ids on those two
     * variants alone cannot miss a revocation.
     */
    public sealed interface MuteResult {

        /**
         * The mute was created, modified or ended.
         *
         * @param punishmentId the LibertyBans punishment ID to persist
         * @param endedMuteIds ids of pre-existing mutes this plugin did not own that were ended to
         *                     make room for the deportation mute; empty in the overwhelmingly
         *                     common case. Never {@code null}. The service layer must log these at
         *                     {@link Level#WARNING} with the acting operator and warn that staff
         *                     member: these punishments are no longer enforced and undeporting will
         *                     not restore them.
         */
        record Success(long punishmentId, @NotNull List<Long> endedMuteIds) implements MuteResult {

            public Success {
                endedMuteIds = List.copyOf(Objects.requireNonNull(endedMuteIds, "endedMuteIds"));
            }

            /**
             * @param punishmentId the LibertyBans punishment ID to persist
             * @return a success that ended no pre-existing mute — the only possible shape for
             *         {@link #updateDeportationMute} and {@link #endDeportationMute}
             */
            public static @NotNull Success of(long punishmentId) {
                return new Success(punishmentId, List.of());
            }

            /** @return {@code true} when a pre-existing mute was revoked to enact this one */
            public boolean endedExistingMutes() {
                return !this.endedMuteIds.isEmpty();
            }
        }

        /**
         * The worst outcome: pre-existing mutes were ended, but the deportation mute was
         * <em>not</em> created. The victim has lost enforcement of a punishment and gained nothing,
         * so this is deliberately not folded into {@link Error} — the caller must be able to tell
         * "nothing happened" from "something was destroyed and the replacement failed" without
         * inspecting a message string.
         *
         * <p>The ended mutes are not re-enacted before returning. A compensating re-enact would
         * need the remaining duration that undoing just discarded, and would mint a new punishment
         * id and start date attributed to the original operator, i.e. it would fabricate history.
         * Reporting the ids truthfully and letting staff decide is the honest option.
         *
         * @param endedMuteIds ids of the mutes that were ended before the failure. Never empty —
         *                     when nothing was ended, {@link Error} is returned instead.
         * @param message      why the deportation mute was not created. Already logged; untrusted
         *                     text — substitute via {@code Placeholder.unparsed}.
         */
        record EndedWithoutMute(@NotNull List<Long> endedMuteIds, @NotNull String message)
            implements MuteResult {

            public EndedWithoutMute {
                endedMuteIds = List.copyOf(Objects.requireNonNull(endedMuteIds, "endedMuteIds"));
                Objects.requireNonNull(message, "message");
            }
        }

        /**
         * The punishment ID this plugin had stored is no longer an active mute: it was undone,
         * expunged or expired outside this plugin. Nothing was changed.
         *
         * @param punishmentId the stale ID that was looked up
         */
        record NotFound(long punishmentId) implements MuteResult {}

        /**
         * LibertyBans reported a failure, <em>and nothing was ended</em>. Already logged at
         * {@link Level#SEVERE} with its stack trace; the message is for staff feedback.
         *
         * <p>That guarantee is what makes this variant safe to handle without thinking about ended
         * mutes: as soon as one pre-existing mute has been revoked, every failure path returns
         * {@link EndedWithoutMute} instead. Both are produced from a single place, so the two cannot
         * drift apart.
         *
         * @param message the failure text. Untrusted — substitute via {@code Placeholder.unparsed}.
         */
        record Error(@NotNull String message) implements MuteResult {
            public Error {
                Objects.requireNonNull(message, "message");
            }
        }
    }

    /**
     * Resolves a UUID to its deportation record. Injected rather than reaching into the data layer,
     * so this class stays independent of persistence and unit-testable. The service layer supplies
     * {@code service::get}.
     */
    @FunctionalInterface
    public interface DeportedLookup {

        /**
         * @param uuid the player to look up
         * @return that player's deportation record, or {@code null} if they are not deported
         */
        @Nullable DeportedPlayer find(@NotNull UUID uuid);
    }

    /**
     * A linked alt — same LibertyBans address graph as {@code /alts} — that is actively deported.
     *
     * @param uuid         the alt's UUID
     * @param displayName  the alt's last known name, from {@link DeportedPlayer#playerName()}
     * @param deportReason the alt's deportation reason. Untrusted text — substitute into messages
     *                     via {@code Placeholder.unparsed}.
     */
    public record LinkedDeportedAccount(@NotNull UUID uuid,
                                        @NotNull String displayName,
                                        @NotNull String deportReason) {

        public LinkedDeportedAccount {
            Objects.requireNonNull(uuid, "uuid");
            Objects.requireNonNull(displayName, "displayName");
            Objects.requireNonNull(deportReason, "deportReason");
        }
    }

    /**
     * Audit timestamps are formatted in UTC with an explicit locale, and the formatter is a single
     * reused immutable instance. {@code SimpleDateFormat} is not thread-safe and silently adopts
     * the default zone and locale, which for an audit trail read by staff in several timezones is
     * ambiguous.
     */
    private static final DateTimeFormatter REASON_TIMESTAMP =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** Marker introducing the completion suffix; used to keep that suffix idempotent. */
    private static final String COMPLETION_MARKER = " - Completed ";

    /** Shortest duration accepted for a temporary punishment; a negative duration throws. */
    private static final Duration MINIMUM_DURATION = Duration.ofSeconds(1);

    private final Logger logger;
    private @Nullable LibertyBans libertyBans;

    /**
     * @param logger the plugin logger, injected so this class does not depend on the plugin class
     */
    public LibertyBansIntegration(@NotNull Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Looks LibertyBans up in the Omnibus registry. Idempotent.
     *
     * @throws UnavailableException if LibertyBans is not registered, or the lookup itself failed.
     *                             The caller is expected to log this and disable the plugin.
     */
    public void initialize() throws UnavailableException {
        if (this.libertyBans != null) {
            return;
        }
        Optional<LibertyBans> provider;
        try {
            Omnibus omnibus = OmnibusProvider.getOmnibus();
            provider = omnibus.getRegistry().getProvider(LibertyBans.class);
        } catch (RuntimeException | LinkageError ex) {
            throw new UnavailableException(
                "Failed to query the Omnibus registry for LibertyBans. Is LibertyBans installed?", ex);
        }
        if (provider.isEmpty()) {
            throw new UnavailableException("LibertyBans is not registered in the Omnibus registry. "
                + "Deportation records every deportation as a LibertyBans mute and cannot run without it.");
        }
        this.libertyBans = provider.get();
        this.logger.info("LibertyBans integration initialized.");
    }

    // ------------------------------------------------------------------------------------------
    // Mutes
    // ------------------------------------------------------------------------------------------

    /**
     * Creates the LibertyBans mute recording a new deportation, attributed to {@code actor},
     * <strong>ending any pre-existing active mute on the victim first</strong>.
     *
     * <p>This is destructive by design — see the class javadoc. Mutes to end are chosen purely by
     * {@code PunishmentSelector} query (active + this player's {@code PlayerVictim} + type
     * {@code MUTE}); no reason text is ever inspected, because "does the reason mention
     * deportation?" is wrong in both directions. They are ended with {@code undoPunishment()}, so
     * they remain in {@code /history}, and their ids come back on the result for the service layer
     * to log and to warn the acting staff member about. Undeporting does not restore them.
     *
     * <p>Only mutes whose victim is exactly this player's UUID are ended. An address-scoped or
     * composite-victim mute that happens to silence this player is left completely alone: it belongs
     * to more than one account and revoking it would reach far beyond this deportation. If such a
     * punishment blocks the deportation mute, that is reported rather than worked around.
     *
     * @param victim             the player being deported
     * @param actor              who issued the deportation. Recorded as the punishment operator so
     *                           {@code /history} attributes the deportation to the right staff
     *                           member.
     * @param reason             the staff-supplied reason
     * @param releaseAt          when the deportation expires, or {@code null} for permanent
     * @param ownedPunishmentId  a punishment id this plugin already owns for this player — normally
     *                           {@link DeportedPlayer#libertyBansPunishmentId()} — or {@code null}
     *                           when none is stored. A mute with this id is skipped by the ending
     *                           pass, so this plugin can never report its own punishment to staff as
     *                           "a mute we revoked". Deliberately has no defaulting overload: a
     *                           caller that forgot it would attribute its own mute to another
     *                           moderator. If the stored id turns out to still be active, no second
     *                           mute can be enacted and {@link MuteResult.Error} says so — amend via
     *                           {@link #updateDeportationMute} instead of re-creating.
     * @return {@link MuteResult.Success} carrying the new punishment ID to persist plus any ended
     *         ids, {@link MuteResult.EndedWithoutMute} when mutes were ended but the deportation
     *         mute could not be created, or {@link MuteResult.Error} when nothing was ended. Never
     *         {@link MuteResult.NotFound}.
     */
    public @NotNull CompletableFuture<MuteResult> applyDeportationMute(@NotNull UUID victim,
                                                                      @NotNull Actor actor,
                                                                      @NotNull String reason,
                                                                      @Nullable Instant releaseAt,
                                                                      @Nullable Long ownedPunishmentId) {
        Objects.requireNonNull(victim, "victim");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(reason, "reason");
        LibertyBans api = this.libertyBans;
        if (api == null) {
            return unavailable();
        }
        // Holds the ids ended so far. Read by every terminal path below — including the outermost
        // exceptionally — so no revocation can be dropped on the floor no matter where a failure
        // surfaces. Immutable snapshots, swapped atomically, since the stages run on LibertyBans'
        // threads.
        AtomicReference<List<Long>> ended = new AtomicReference<>(List.of());
        return endPreExistingMutes(api, victim, ownedPunishmentId, ended)
            .thenCompose(ending -> ending.failure() != null
                ? completed(new MuteResult.EndedWithoutMute(ended.get(), ending.failure()))
                : enactDeportationMute(api, victim, actor, reason, releaseAt,
                    ended.get(), ending.retainedOwnedMuteId()))
            .exceptionally(ex -> failure(ended.get(), ex,
                "Failed to apply deportation mute for " + victim));
    }

    /**
     * Rewrites the reason and end date of an existing deportation mute, addressed strictly by the
     * ID this plugin persisted for it.
     *
     * <p>Deliberately takes no {@link Actor}. {@code PunishmentEditor} exposes only
     * {@code setReason}, {@code setScope}, {@code setEndDate}, {@code extendEndDate} and
     * {@code setEscalationTrack} — LibertyBans provides no way to reattribute a punishment's
     * operator. Editing therefore preserves the original issuer, which is the correct audit
     * semantic: the punishment <em>was</em> issued by that person and later amended.
     * Re-attribution would mean revoking and re-enacting, which changes the punishment ID and
     * splits one deportation into two history entries.
     *
     * @param victim       the deported player, cross-checked against the punishment's victim
     * @param punishmentId the ID previously returned by {@link #applyDeportationMute}
     * @param reason       the new staff-supplied reason
     * @param releaseAt    the new expiry, or {@code null} for permanent
     * @return {@link MuteResult.Success} — always with an empty
     *         {@link MuteResult.Success#endedMuteIds()}, since editing a mute in place ends nothing
     *         — or {@link MuteResult.NotFound} or {@link MuteResult.Error}. Never
     *         {@link MuteResult.EndedWithoutMute}.
     */
    public @NotNull CompletableFuture<MuteResult> updateDeportationMute(@NotNull UUID victim,
                                                                       long punishmentId,
                                                                       @NotNull String reason,
                                                                       @Nullable Instant releaseAt) {
        Objects.requireNonNull(victim, "victim");
        Objects.requireNonNull(reason, "reason");
        LibertyBans api = this.libertyBans;
        if (api == null) {
            return unavailable();
        }
        return resolveOwnedMute(api, victim, punishmentId)
            .thenCompose(resolution -> switch (resolution) {
                case Resolution.Terminal terminal -> completed(terminal.result());
                case Resolution.Owned owned -> modifyDeportationMute(owned.punishment(), reason, releaseAt);
            })
            .exceptionally(ex -> failure(ex,
                "Failed to update deportation mute " + punishmentId + " for " + victim));
    }

    /**
     * Closes out a deportation mute when the player is undeported or the deportation expires:
     * stamps a completion timestamp onto the reason, then undoes the punishment.
     *
     * <p>The punishment is <em>undone</em> rather than given an end date of "now".
     * {@code Punishment#undoPunishment()} documents that "unenforcement implies purging of this
     * punishment from any local caches", which is what actually releases LibertyBans' mute cache; a
     * merely edited end date carries no such guarantee, so the player could remain unable to chat
     * until the cache happened to expire. An undone punishment is still a historical punishment
     * (see the {@code space.arim.libertybans.api.punish} package docs), so nothing leaves
     * {@code /history}.
     *
     * <p>The original {@code (Expiry: ...)} text is left intact — it records what was originally
     * ordered, which is the point of an audit trail — and the completion suffix is idempotent, so
     * calling this twice refreshes the timestamp instead of stacking {@code " - Completed ..."}
     * fragments.
     *
     * <p><strong>This does not restore any mute that {@link #applyDeportationMute} ended.</strong>
     * That omission is intentional — see "Undeporting does not restore an ended mute" in the class
     * javadoc for why re-enacting one would fabricate history rather than repair it. The ids were
     * reported to staff at deport time; re-issuing is a human decision.
     *
     * @param victim       the deported player, cross-checked against the punishment's victim
     * @param punishmentId the ID previously returned by {@link #applyDeportationMute}
     * @return {@link MuteResult.Success} — always with an empty
     *         {@link MuteResult.Success#endedMuteIds()}, since this ends only this plugin's own mute
     *         — or {@link MuteResult.NotFound} or {@link MuteResult.Error}. Never
     *         {@link MuteResult.EndedWithoutMute}.
     */
    public @NotNull CompletableFuture<MuteResult> endDeportationMute(@NotNull UUID victim, long punishmentId) {
        Objects.requireNonNull(victim, "victim");
        LibertyBans api = this.libertyBans;
        if (api == null) {
            return unavailable();
        }
        return resolveOwnedMute(api, victim, punishmentId)
            .thenCompose(resolution -> switch (resolution) {
                case Resolution.Terminal terminal -> completed(terminal.result());
                case Resolution.Owned owned -> completeAndUndo(owned.punishment());
            })
            .exceptionally(ex -> failure(ex,
                "Failed to end deportation mute " + punishmentId + " for " + victim));
    }

    // ------------------------------------------------------------------------------------------
    // Linked alts
    // ------------------------------------------------------------------------------------------

    /**
     * Finds accounts LibertyBans considers linked to {@code subject} — the same address graph
     * {@code /alts} uses — which are also actively deported.
     *
     * @param subject        the player whose alts to search for
     * @param currentAddress the subject's current address when they are online, or {@code null} to
     *                       fall back to the most recent address LibertyBans has recorded. Resolve
     *                       this on the main thread before calling, e.g.
     *                       {@code player.getAddress().getAddress()}.
     * @param lookup         resolves a UUID to its deportation record
     * @return the deported linked accounts sorted by name; empty when the subject has no recorded
     *         address, when nothing matched, or when the query failed. A failure is logged at
     *         {@link Level#SEVERE}, never surfaced as a silently partial list.
     */
    public @NotNull CompletableFuture<List<LinkedDeportedAccount>> findDeportedLinkedAlts(
        @NotNull UUID subject,
        @Nullable InetAddress currentAddress,
        @NotNull DeportedLookup lookup
    ) {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(lookup, "lookup");
        LibertyBans api = this.libertyBans;
        if (api == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        return resolveAddress(api, subject, currentAddress)
            .thenCompose(address -> {
                if (address.isEmpty()) {
                    return CompletableFuture.completedFuture(List.<LinkedDeportedAccount>of());
                }
                return api.getAccountSupervisor()
                    .detectAlts(subject, address.get())
                    .build()
                    .detect()
                    .toCompletableFuture()
                    .thenApply(alts -> toDeportedLinkedAccounts(alts, lookup));
            })
            .exceptionally(ex -> {
                this.logger.log(Level.SEVERE, "Failed to look up deported linked alts for " + subject,
                    Throwables.unwrap(ex));
                return List.of();
            });
    }

    private @NotNull CompletableFuture<Optional<NetworkAddress>> resolveAddress(@NotNull LibertyBans api,
                                                                               @NotNull UUID subject,
                                                                               @Nullable InetAddress currentAddress) {
        if (currentAddress != null) {
            return CompletableFuture.completedFuture(Optional.of(NetworkAddress.of(currentAddress)));
        }
        return api.getAccountSupervisor()
            .findAccountsMatching(subject)
            .toCompletableFuture()
            .thenApply(accounts -> accounts.stream()
                .filter(account -> account.uuid().equals(subject))
                .max(Comparator.comparing(KnownAccount::recorded))
                .map(KnownAccount::address));
    }

    private @NotNull List<LinkedDeportedAccount> toDeportedLinkedAccounts(@NotNull List<? extends AltAccount> alts,
                                                                         @NotNull DeportedLookup lookup) {
        List<LinkedDeportedAccount> linked = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (AltAccount alt : alts) {
            UUID uuid = alt.uuid();
            if (!seen.add(uuid)) {
                continue;
            }
            DeportedPlayer deported = lookup.find(uuid);
            if (deported == null) {
                continue;
            }
            linked.add(new LinkedDeportedAccount(uuid, deported.playerName(), deported.reason()));
        }
        linked.sort(Comparator.comparing(LinkedDeportedAccount::displayName, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(linked);
    }

    // ------------------------------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------------------------------

    /**
     * Result of resolving a stored punishment ID: either the punishment this plugin owns, or a
     * terminal {@link MuteResult} to hand straight back. Kept separate from {@code MuteResult} so
     * every permitted subtype of that public sealed interface stays public, and callers outside
     * this package can still switch over it exhaustively.
     */
    private sealed interface Resolution {

        record Owned(@NotNull Punishment punishment) implements Resolution {}

        record Terminal(@NotNull MuteResult result) implements Resolution {}
    }

    /**
     * Resolves the punishment ID this plugin stored, verifying it is still an active mute belonging
     * to the expected victim. Ownership is established by ID alone; the reason text is never
     * inspected.
     */
    private @NotNull CompletableFuture<Resolution> resolveOwnedMute(@NotNull LibertyBans api,
                                                                   @NotNull UUID victim,
                                                                   long punishmentId) {
        return api.getSelector()
            .getActivePunishmentByIdAndType(punishmentId, PunishmentType.MUTE)
            .toCompletableFuture()
            .thenApply(found -> {
                if (found.isEmpty()) {
                    return new Resolution.Terminal(new MuteResult.NotFound(punishmentId));
                }
                Punishment punishment = found.get();
                Victim actual = punishment.getVictim();
                if (!(actual instanceof PlayerVictim player) || !player.getUUID().equals(victim)) {
                    // The stored ID points at somebody else's punishment: refuse to touch it.
                    this.logger.warning("Stored deportation punishment " + punishmentId + " belongs to victim "
                        + actual + ", not " + victim + "; refusing to modify it.");
                    return new Resolution.Terminal(new MuteResult.Error(
                        "stored punishment " + punishmentId + " does not belong to this player"));
                }
                return new Resolution.Owned(punishment);
            });
    }

    /**
     * Outcome of the ending pass, separate from {@code MuteResult} because the ended ids themselves
     * live in the caller's {@link AtomicReference} and must be readable even if this pass blows up.
     *
     * @param failure             why ending stopped early, or {@code null} when every selected mute
     *                            was dealt with. A non-null value means the deportation mute must
     *                            not be attempted: at least one mute is still active, so
     *                            {@code enactPunishment} would be guaranteed to yield empty anyway.
     * @param retainedOwnedMuteId the id of this plugin's own still-active mute that the pass skipped,
     *                            or {@code null}. Present only to explain the subsequent conflict.
     */
    private record Ending(@Nullable String failure, @Nullable Long retainedOwnedMuteId) {}

    /**
     * Ends every active mute on {@code victim} whose victim is exactly that player, skipping one id
     * this plugin already owns. Selection is by query only — no reason text is read, and no reason is
     * rewritten, so the ended punishments keep their original wording in {@code /history}.
     *
     * <p>Mutes are ended one at a time rather than in parallel: LibertyBans allows at most one active
     * mute per victim, so the list is normally empty or a single element, and serialising keeps the
     * log order deterministic and the "stop at the first failure" rule meaningful.
     */
    private @NotNull CompletableFuture<Ending> endPreExistingMutes(@NotNull LibertyBans api,
                                                                  @NotNull UUID victim,
                                                                  @Nullable Long ownedPunishmentId,
                                                                  @NotNull AtomicReference<List<Long>> ended) {
        return api.getSelector()
            .selectionBuilder()
            .selectActiveOnly(true)
            .victim(PlayerVictim.of(victim))
            .type(PunishmentType.MUTE)
            .build()
            .getAllSpecificPunishments()
            .toCompletableFuture()
            .thenCompose(mutes -> endNextMute(List.copyOf(mutes), 0, victim, ownedPunishmentId, ended, null));
    }

    private @NotNull CompletableFuture<Ending> endNextMute(@NotNull List<Punishment> mutes,
                                                          int index,
                                                          @NotNull UUID victim,
                                                          @Nullable Long ownedPunishmentId,
                                                          @NotNull AtomicReference<List<Long>> ended,
                                                          @Nullable Long retainedOwnedMuteId) {
        if (index >= mutes.size()) {
            return CompletableFuture.completedFuture(new Ending(null, retainedOwnedMuteId));
        }
        Punishment mute = mutes.get(index);
        long muteId = mute.getIdentifier();
        if (ownedPunishmentId != null && ownedPunishmentId == muteId) {
            // Ours already, by the same rule used everywhere in this class: stored id plus a victim
            // match (the selection guarantees the victim). Leaving it alone means enactPunishment
            // will refuse a second mute, which is the correct answer — the caller wanted a new
            // deportation but this player already has a live one and should be amended instead.
            this.logger.warning("Deportation mute " + muteId + " for " + victim + " is still active while "
                + "creating a new deportation mute; leaving it in place. updateDeportationMute is the "
                + "correct call for an existing deportation.");
            return endNextMute(mutes, index + 1, victim, ownedPunishmentId, ended, muteId);
        }
        return mute.undoPunishment()
            .toCompletableFuture()
            .handle((undone, ex) -> {
                if (ex != null) {
                    this.logger.log(Level.SEVERE, "Failed to end pre-existing mute " + muteId + " for " + victim
                        + " while enacting a deportation mute; stopping before any mute is created.",
                        Throwables.unwrap(ex));
                    return CompletableFuture.completedFuture(
                        new Ending(Throwables.message(ex), retainedOwnedMuteId));
                }
                if (Boolean.TRUE.equals(undone)) {
                    ended.updateAndGet(previous -> append(previous, muteId));
                    // WARNING, not INFO: this revoked a punishment this plugin did not issue.
                    this.logger.warning("Ended pre-existing mute " + muteId + " for " + victim
                        + " so that a deportation mute could be enacted. It remains in /history as an undone "
                        + "punishment, but it is no longer enforced and undeporting will not restore it.");
                } else {
                    // undoPunishment yields false when the punishment was not active after all —
                    // expired or undone elsewhere between the selection and now. Nothing was
                    // destroyed, so it is not reported to staff as an ended mute.
                    this.logger.fine("Pre-existing mute " + muteId + " for " + victim
                        + " was already inactive; nothing to end.");
                }
                return endNextMute(mutes, index + 1, victim, ownedPunishmentId, ended, retainedOwnedMuteId);
            })
            .thenCompose(stage -> stage);
    }

    private @NotNull CompletableFuture<MuteResult> enactDeportationMute(@NotNull LibertyBans api,
                                                                       @NotNull UUID victim,
                                                                       @NotNull Actor actor,
                                                                       @NotNull String reason,
                                                                       @Nullable Instant releaseAt,
                                                                       @NotNull List<Long> endedMuteIds,
                                                                       @Nullable Long retainedOwnedMuteId) {
        DraftPunishment draft = api.getDrafter()
            .draftBuilder()
            .type(PunishmentType.MUTE)
            .victim(PlayerVictim.of(victim))
            .operator(actor.toOperator())
            .reason(deportationReason(reason, releaseAt))
            .duration(toDuration(releaseAt))
            .build();
        return draft.enactPunishment()
            .toCompletableFuture()
            .thenApply(enacted -> {
                if (enacted.isPresent()) {
                    return new MuteResult.Success(enacted.get().getIdentifier(), endedMuteIds);
                }
                // Every mute we were willing to end has been ended, so an empty optional here means
                // something outside our reach is in the way: this plugin's own retained mute, an
                // active ban, an address-scoped or composite-victim mute, or a mute created
                // concurrently in the window since the selection.
                String message = retainedOwnedMuteId != null
                    ? "punishment " + retainedOwnedMuteId + " is already an active deportation mute for this "
                        + "player; amend that instead of creating a second one"
                    : "LibertyBans rejected the deportation mute: another active ban or mute for this player "
                        + "is in the way, and it is not one this plugin will revoke";
                this.logger.warning("Deportation mute for " + victim + " was not created: " + message);
                return endedMuteIds.isEmpty()
                    ? (MuteResult) new MuteResult.Error(message)
                    : new MuteResult.EndedWithoutMute(endedMuteIds, message);
            });
    }

    /** @return {@code list} plus {@code value}, as a new immutable list */
    private static @NotNull List<Long> append(@NotNull List<Long> list, long value) {
        List<Long> grown = new ArrayList<>(list);
        grown.add(value);
        return List.copyOf(grown);
    }

    private @NotNull CompletableFuture<MuteResult> modifyDeportationMute(@NotNull Punishment punishment,
                                                                        @NotNull String reason,
                                                                        @Nullable Instant releaseAt) {
        long previousId = punishment.getIdentifier();
        return punishment.modifyPunishment(editor -> {
            editor.setReason(deportationReason(reason, releaseAt));
            editor.setEndDate(releaseAt == null ? Punishment.PERMANENT_END_DATE : releaseAt);
        }).thenApply(modified -> {
            if (modified.isEmpty()) {
                // Empty means the punishment has since been expunged.
                return (MuteResult) new MuteResult.NotFound(previousId);
            }
            long modifiedId = modified.get().getIdentifier();
            if (modifiedId != previousId) {
                this.logger.warning("LibertyBans punishment ID changed while modifying a deportation mute: "
                    + previousId + " -> " + modifiedId + "; the new ID must be persisted.");
            }
            return MuteResult.Success.of(modifiedId);
        }).toCompletableFuture();
    }

    private @NotNull CompletableFuture<MuteResult> completeAndUndo(@NotNull Punishment punishment) {
        long previousId = punishment.getIdentifier();
        String completedReason = withCompletionStamp(punishment.getReason(), Instant.now());
        return punishment.modifyPunishment(editor -> editor.setReason(completedReason))
            .thenCompose(modified -> {
                if (modified.isEmpty()) {
                    return completed(new MuteResult.NotFound(previousId));
                }
                // modifyPunishment invalidates the old instance; act on the one it returned.
                Punishment current = modified.get();
                return current.undoPunishment()
                    .thenApply(undone -> {
                        if (!Boolean.TRUE.equals(undone)) {
                            // Already inactive (expired, or undone elsewhere). The desired end
                            // state holds, so this is not an error.
                            this.logger.fine("Deportation mute " + current.getIdentifier()
                                + " was already inactive when undoing it.");
                        }
                        return (MuteResult) MuteResult.Success.of(current.getIdentifier());
                    })
                    .toCompletableFuture();
            })
            .toCompletableFuture();
    }

    /**
     * Appends the completion stamp idempotently: any previous stamp is truncated first, so repeated
     * undeports refresh the timestamp instead of stacking suffixes indefinitely.
     *
     * @param reason      the current punishment reason, tolerating {@code null}
     * @param completedAt when the deportation was completed
     * @return the reason with exactly one completion stamp
     */
    static @NotNull String withCompletionStamp(@Nullable String reason, @NotNull Instant completedAt) {
        String base = reason == null ? "" : reason;
        int marker = base.indexOf(COMPLETION_MARKER);
        if (marker >= 0) {
            base = base.substring(0, marker);
        }
        return base + COMPLETION_MARKER + REASON_TIMESTAMP.format(completedAt) + " UTC";
    }

    private static @NotNull String deportationReason(@NotNull String reason, @Nullable Instant releaseAt) {
        if (releaseAt == null) {
            return "Deportation: " + reason + " (Expiry: None)";
        }
        return "Deportation: " + reason + " (Expiry: " + REASON_TIMESTAMP.format(releaseAt) + " UTC)";
    }

    /**
     * @param releaseAt the expiry, or {@code null} for permanent
     * @return the punishment duration. {@link Duration#ZERO} means permanent to LibertyBans, and a
     *         release time already in the past is clamped, because a negative duration throws
     *         {@code IllegalArgumentException}.
     */
    private static @NotNull Duration toDuration(@Nullable Instant releaseAt) {
        if (releaseAt == null) {
            return Duration.ZERO;
        }
        Duration duration = Duration.between(Instant.now(), releaseAt);
        return duration.compareTo(MINIMUM_DURATION) < 0 ? MINIMUM_DURATION : duration;
    }

    private static @NotNull CompletableFuture<MuteResult> completed(@NotNull MuteResult result) {
        return CompletableFuture.completedFuture(result);
    }

    /**
     * Defence in depth only. LibertyBans is a required dependency and {@link #initialize()} fails
     * startup when it is missing, so this is unreachable in normal operation; it exists so a
     * misordered startup produces a logged {@link MuteResult.Error} rather than a
     * {@code NullPointerException} inside an async callback. It is deliberately not its own result
     * variant — a variant no caller can reach still costs every caller an exhaustive-switch branch
     * carrying operator-facing prose no operator will ever read.
     */
    private static @NotNull CompletableFuture<MuteResult> unavailable() {
        return completed(new MuteResult.Error("LibertyBans is unavailable"));
    }

    /** For paths that cannot have ended anything: {@code updateDeportationMute} and
     * {@code endDeportationMute}. */
    private @NotNull MuteResult failure(@NotNull Throwable ex, @NotNull String message) {
        return failure(List.of(), ex, message);
    }

    /**
     * Logs a failure and picks the variant that tells the truth about side effects:
     * {@link MuteResult.EndedWithoutMute} once a mute has been revoked, plain
     * {@link MuteResult.Error} while nothing has been. This is the single place that decision is
     * made, which is what keeps the invariant "{@code Error} implies nothing was ended" honest.
     */
    private @NotNull MuteResult failure(@NotNull List<Long> endedMuteIds,
                                        @NotNull Throwable ex,
                                        @NotNull String message) {
        this.logger.log(Level.SEVERE, message, Throwables.unwrap(ex));
        String text = Throwables.message(ex);
        return endedMuteIds.isEmpty()
            ? new MuteResult.Error(text)
            : new MuteResult.EndedWithoutMute(endedMuteIds, text);
    }
}
