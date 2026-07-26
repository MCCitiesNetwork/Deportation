package net.minecraftcitiesnetwork.deportation.service;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Outcome of {@link DeportationService#undeport}.
 */
public sealed interface UndeportResult {

    /**
     * The deportation was released: the row is gone, the cache entry is gone, the mute is closed
     * out, the group membership is removed, the configured {@code undeport-commands} have run and
     * {@code PlayerUndeportedEvent} has been fired.
     *
     * @param previous the record as it stood immediately before release
     */
    record Success(@NotNull DeportedPlayer previous) implements UndeportResult {
        public Success {
            Objects.requireNonNull(previous, "previous");
        }
    }

    /**
     * There was nothing to release.
     *
     * <p>Also the answer when a release was already in flight for this player and had completed by
     * the time this one reached the front of the per-player queue — that is the re-entrancy guard
     * the 60-second expiration task needs, and it is why a slow LibertyBans call can no longer
     * produce two events and two group removals for one deportation.
     *
     * <p>Likewise the answer when an expiry-driven release finds the deportation is no longer
     * expired, i.e. staff re-deported or extended the player while the expiry was queued.
     */
    record NotDeported() implements UndeportResult {}

    /**
     * The release failed and the deportation still stands.
     *
     * @param message the failure text, already logged with its stack trace. Untrusted — substitute
     *                via {@code MessageContainer.value(...)}.
     */
    record Error(@NotNull String message) implements UndeportResult {
        public Error {
            Objects.requireNonNull(message, "message");
        }
    }
}
