package net.minecraftcitiesnetwork.deportation.service;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Outcome of {@link DeportationService#deport}.
 *
 * <p>Sealed so a caller has to handle every case: the previous code path reported success to staff
 * whatever happened, including when the database write had thrown and the deportation existed
 * nowhere but in the LibertyBans history.
 */
public sealed interface DeportResult {

    /**
     * A new deportation was persisted.
     *
     * @param record  the record as it was written
     * @param warning operator-facing text about something the acting staff member must be told even
     *                though the deportation itself succeeded, or {@code null} when there is nothing
     *                to say. Two things put text here: a part of the deportation that could not be
     *                applied (a missing LuckPerms group, an unreachable LibertyBans), and — always,
     *                never conditionally — the ids of any pre-existing LibertyBans mute that was
     *                <em>ended</em> to make room for the deportation mute. Revoking another
     *                moderator's mute is an accepted trade-off; doing it silently is not.
     *                Untrusted text — substitute it with {@code MessageContainer.value(...)}, never
     *                {@code Placeholder.parsed}.
     */
    record Success(@NotNull DeportedPlayer record, @Nullable String warning) implements DeportResult {
        public Success {
            Objects.requireNonNull(record, "record");
        }
    }

    /**
     * An existing deportation was amended (new reason and/or new expiry). One upsert, never a
     * delete followed by an insert.
     *
     * @param record  the record as it was written
     * @param warning as {@link Success#warning()}
     */
    record Updated(@NotNull DeportedPlayer record, @Nullable String warning) implements DeportResult {
        public Updated {
            Objects.requireNonNull(record, "record");
        }
    }

    /**
     * The target has never played on this server, so there is nothing to deport.
     *
     * @param name the best name available for the target; the caller may show this verbatim. Never
     *             {@code null}, which is what the old call sites got out of
     *             {@code OfflinePlayer#getName()} in exactly this branch — and then NPE'd on.
     */
    record PlayerNotFound(@NotNull String name) implements DeportResult {
        public PlayerNotFound {
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * Nothing was persisted. The cache is untouched and no restriction was applied.
     *
     * @param message the failure text, already logged with its stack trace. Untrusted — substitute
     *                via {@code MessageContainer.value(...)}.
     */
    record Error(@NotNull String message) implements DeportResult {
        public Error {
            Objects.requireNonNull(message, "message");
        }
    }
}
