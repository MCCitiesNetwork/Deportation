package com.minecraftcitiesnetwork.deportation.libertybans;

import com.minecraftcitiesnetwork.deportation.IntegrationUnavailableException;
import com.minecraftcitiesnetwork.deportation.concurrent.Throwables;
import com.minecraftcitiesnetwork.deportation.duration.UtcTimestamp;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import space.arim.libertybans.api.ConsoleOperator;
import space.arim.libertybans.api.LibertyBans;
import space.arim.libertybans.api.NetworkAddress;
import space.arim.libertybans.api.Operator;
import space.arim.libertybans.api.PlayerOperator;
import space.arim.libertybans.api.PlayerVictim;
import space.arim.libertybans.api.PunishmentType;
import space.arim.libertybans.api.punish.Punishment;
import space.arim.libertybans.api.user.AltAccount;
import space.arim.libertybans.api.user.KnownAccount;
import space.arim.omnibus.OmnibusProvider;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Records each deportation as a LibertyBans {@link PunishmentType#MUTE}, so that it appears in
 * {@code /history} and {@code /alts} beside ordinary punishments and the player really is muted.
 *
 * <h2>Ownership is decided by id, never by reason text</h2>
 * A mute is this plugin's when its id is the stored one and its victim is the deported player. A staff mute
 * that mentions a deportation is not ours, and ours stays ours when staff reword it.
 *
 * <h2>Other people's mutes are ended, and not restored</h2>
 * LibertyBans allows one active mute per player, so a deportation first ends the one that is there. It is
 * undone rather than expunged: it stays in {@code /history} with its operator and reason, and only stops
 * being enforced. Undeporting does not bring it back, because that would mean a new punishment, with a new
 * id, start date and guessed duration, in the name of a moderator who never issued it. Staff are told the
 * ids when they deport, and can issue the mutes again.
 *
 * <h2>Threading</h2>
 * Nothing here touches Bukkit. Callbacks run on LibertyBans' own threads.
 */
public final class LibertyBansIntegration implements DeportationMutes, LinkedAccounts {

    /** LibertyBans rejects a negative duration, and reads zero as permanent. */
    private static final Duration MINIMUM_DURATION = Duration.ofSeconds(1);

    private final LibertyBans api;
    private final Logger logger;

    private LibertyBansIntegration(@NotNull LibertyBans api, @NotNull Logger logger) {
        this.api = api;
        this.logger = logger;
    }

    /** @throws IntegrationUnavailableException if LibertyBans is not registered, or could not be looked up */
    public static @NotNull LibertyBansIntegration connect(@NotNull Logger logger)
            throws IntegrationUnavailableException {
        Objects.requireNonNull(logger, "logger");
        Optional<LibertyBans> provider;
        try {
            provider = OmnibusProvider.getOmnibus().getRegistry().getProvider(LibertyBans.class);
        } catch (RuntimeException | LinkageError ex) {
            throw new IntegrationUnavailableException(
                    "Failed to query the Omnibus registry for LibertyBans. Is LibertyBans installed?", ex);
        }
        return new LibertyBansIntegration(provider.orElseThrow(() -> new IntegrationUnavailableException(
                "LibertyBans is not registered in the Omnibus registry. Deportation records every "
                        + "deportation as a LibertyBans mute and cannot run without it.", null)), logger);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Only mutes on exactly this player are ended. One that covers an address reaches other accounts too,
     * so it is left alone even when it stands in the way.
     */
    @Override
    public @NotNull CompletableFuture<CreateResult> applyDeportationMute(@NotNull UUID victim,
                                                                         @NotNull Actor actor,
                                                                         @NotNull String reason,
                                                                         @Nullable Instant releaseAt) {
        Objects.requireNonNull(victim, "victim");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(reason, "reason");
        // Filled as each mute ends, so that a failure halfway still reports the ones already gone. The
        // stages run one after another, so a plain list is safe.
        List<Long> ended = new ArrayList<>();
        return this.api.getSelector()
                .selectionBuilder()
                .selectActiveOnly(true)
                .victim(PlayerVictim.of(victim))
                .type(PunishmentType.MUTE)
                .build()
                .getAllSpecificPunishments()
                .toCompletableFuture()
                .thenCompose(mutes -> endAll(mutes, ended))
                .thenCompose(ignored -> enact(victim, actor, reason, releaseAt))
                .handle((created, ex) -> {
                    if (ex != null) {
                        logFailure(ex, "Could not create the deportation mute for " + victim);
                    }
                    return new CreateResult(created, ended);
                });
    }

    private static @NotNull CompletableFuture<Void> endAll(@NotNull List<? extends Punishment> mutes,
                                                           @NotNull List<Long> ended) {
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (Punishment mute : mutes) {
            chain = chain.thenCompose(ignored -> mute.undoPunishment().toCompletableFuture())
                    .thenAccept(undone -> {
                        // False means it had already expired or been undone, so nothing was revoked.
                        if (undone) {
                            ended.add(mute.getIdentifier());
                        }
                    });
        }
        return chain;
    }

    /** @return the new punishment's id, or {@code null} when LibertyBans refused it */
    private @NotNull CompletableFuture<@Nullable Long> enact(@NotNull UUID victim, @NotNull Actor actor,
                                                             @NotNull String reason,
                                                             @Nullable Instant releaseAt) {
        return this.api.getDrafter()
                .draftBuilder()
                .type(PunishmentType.MUTE)
                .victim(PlayerVictim.of(victim))
                .operator(operator(actor))
                .reason(deportationReason(reason, releaseAt))
                .duration(toDuration(releaseAt))
                .build()
                .enactPunishment()
                .toCompletableFuture()
                .thenApply(enacted -> {
                    if (enacted.isEmpty()) {
                        this.logger.warning("LibertyBans refused the deportation mute for " + victim + ": another"
                                + " active mute is in the way, and it is not one this plugin will revoke.");
                        return null;
                    }
                    return enacted.get().getIdentifier();
                });
    }

    @Override
    public @NotNull CompletableFuture<UpdateResult> updateDeportationMute(@NotNull UUID victim,
                                                                          long punishmentId,
                                                                          @NotNull String reason,
                                                                          @Nullable Instant releaseAt) {
        Objects.requireNonNull(victim, "victim");
        Objects.requireNonNull(reason, "reason");
        return modifyOwnedMute(victim, punishmentId, ignored -> deportationReason(reason, releaseAt),
                releaseAt == null ? Punishment.PERMANENT_END_DATE : releaseAt)
                .thenApply(modified -> modified.isPresent() ? UpdateResult.UPDATED : UpdateResult.NOT_FOUND)
                .exceptionally(ex -> {
                    logFailure(ex, "Could not update deportation mute #" + punishmentId + " for " + victim);
                    return UpdateResult.ERROR;
                });
    }

    /**
     * {@inheritDoc}
     *
     * <p>The mute is undone rather than given an end date of now, because only undoing clears it from
     * LibertyBans' cache, and until then the player could still not chat.
     */
    @Override
    public @NotNull CompletableFuture<Boolean> endDeportationMute(@NotNull UUID victim, long punishmentId) {
        Objects.requireNonNull(victim, "victim");
        return modifyOwnedMute(victim, punishmentId,
                current -> current + " - Completed " + UtcTimestamp.format(Instant.now()), null)
                .thenCompose(modified -> modified.isPresent()
                        ? modified.get().undoPunishment().toCompletableFuture()
                        : CompletableFuture.completedFuture(false))
                // False only says that there was nothing left to undo.
                .thenApply(ignored -> true)
                .exceptionally(ex -> {
                    logFailure(ex, "Could not close deportation mute #" + punishmentId + " for " + victim);
                    return false;
                });
    }

    /**
     * Edits the mute stored for a deportation, after checking that it is active and belongs to the player.
     *
     * @param reason turns the current reason into the new one
     * @param endsAt the new end date, or {@code null} to keep the current one
     * @return the edited mute, which replaces the old instance, or empty when there is none to edit
     */
    private @NotNull CompletableFuture<Optional<Punishment>> modifyOwnedMute(
            @NotNull UUID victim, long punishmentId, @NotNull Function<String, String> reason,
            @Nullable Instant endsAt) {
        return this.api.getSelector()
                .getActivePunishmentByIdAndType(punishmentId, PunishmentType.MUTE)
                .toCompletableFuture()
                .thenCompose(found -> {
                    if (found.isEmpty()) {
                        return CompletableFuture.completedFuture(Optional.<Punishment>empty());
                    }
                    Punishment mute = found.get();
                    if (!mute.getVictim().equals(PlayerVictim.of(victim))) {
                        throw new IllegalStateException("Punishment " + punishmentId + " belongs to "
                                + mute.getVictim() + ", so it is left alone");
                    }
                    return mute.modifyPunishment(editor -> {
                        editor.setReason(reason.apply(mute.getReason()));
                        if (endsAt != null) {
                            editor.setEndDate(endsAt);
                        }
                    }).toCompletableFuture();
                });
    }

    @Override
    public @NotNull CompletableFuture<Set<UUID>> linkedTo(@NotNull UUID subject,
                                                          @Nullable InetAddress currentAddress) {
        Objects.requireNonNull(subject, "subject");
        return address(subject, currentAddress)
                .thenCompose(address -> address.isEmpty()
                        ? CompletableFuture.completedFuture(List.<AltAccount>of())
                        : this.api.getAccountSupervisor()
                                .detectAlts(subject, address.get())
                                .build()
                                .detect()
                                .toCompletableFuture())
                .thenApply(alts -> alts.stream()
                        .map(AltAccount::uuid)
                        .filter(alt -> !alt.equals(subject))
                        .collect(Collectors.toUnmodifiableSet()))
                .exceptionally(ex -> {
                    logFailure(ex, "Could not look up the linked accounts of " + subject);
                    return Set.of();
                });
    }

    private @NotNull CompletableFuture<Optional<NetworkAddress>> address(@NotNull UUID subject,
                                                                         @Nullable InetAddress currentAddress) {
        if (currentAddress != null) {
            return CompletableFuture.completedFuture(Optional.of(NetworkAddress.of(currentAddress)));
        }
        return this.api.getAccountSupervisor()
                .findAccountsMatching(subject)
                .toCompletableFuture()
                .thenApply(accounts -> accounts.stream()
                        .filter(account -> account.uuid().equals(subject))
                        .max(Comparator.comparing(KnownAccount::recorded))
                        .map(KnownAccount::address));
    }

    private static @NotNull String deportationReason(@NotNull String reason, @Nullable Instant releaseAt) {
        return "Deportation: " + reason + " (Expiry: "
                + (releaseAt == null ? "None" : UtcTimestamp.format(releaseAt)) + ")";
    }

    private static @NotNull Duration toDuration(@Nullable Instant releaseAt) {
        if (releaseAt == null) {
            return Duration.ZERO;
        }
        Duration duration = Duration.between(Instant.now(), releaseAt);
        return duration.compareTo(MINIMUM_DURATION) < 0 ? MINIMUM_DURATION : duration;
    }

    private static @NotNull Operator operator(@NotNull Actor actor) {
        return actor.uuid() == null ? ConsoleOperator.INSTANCE : PlayerOperator.of(actor.uuid());
    }

    private void logFailure(@NotNull Throwable ex, @NotNull String message) {
        this.logger.log(Level.SEVERE, message, Throwables.unwrap(ex));
    }
}
