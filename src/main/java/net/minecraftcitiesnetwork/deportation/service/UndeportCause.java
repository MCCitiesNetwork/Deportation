package net.minecraftcitiesnetwork.deportation.service;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Why a deportation ended, and — when someone ended it — who.
 *
 * <p>This is the whole reason {@link DeportationService#undeport} takes a cause instead of a
 * {@code boolean expired}: three separate call sites (the {@code /undeport} command, the periodic
 * expiration task and the "expired while offline" branch of the join listener) each used to
 * implement their own subset of the release steps, and those subsets had drifted apart — the join
 * path ended neither the LibertyBans mute nor the LuckPerms membership, and only the task ever told
 * the player anything. The cause is now data carried through one implementation, so every release
 * performs every step and only the wording differs.
 *
 * <p>The operator travels with the cause rather than as a separate parameter, which makes the
 * illegal combination unrepresentable: an expiry has nobody to attribute it to, so there is no way
 * to pass an operator alongside one and no need for the service to defensively discard it.
 */
public sealed interface UndeportCause {

    /** The one and only expiry cause; it carries no state. */
    Expired EXPIRED = new Expired();

    /** The staff member who ended it, or {@code null} for the console and for any expiry. */
    @Nullable UUID operator();

    /** {@code true} when a person ended this early rather than it running its course. */
    boolean manual();

    /** Short label for a log line. */
    @NotNull String label();

    /**
     * A staff member or the console ran {@code /undeport}.
     *
     * @param operator the acting staff member, or {@code null} for the console
     */
    record Manual(@Nullable UUID operator) implements UndeportCause {

        @Override
        public boolean manual() {
            return true;
        }

        @Override
        public @NotNull String label() {
            return "manual undeport";
        }
    }

    /**
     * The release time passed.
     *
     * <p>Covers both the periodic sweep noticing and a join revealing that it lapsed while the
     * player was offline. Those were once separate causes, but nothing ever branched on the
     * difference — every consumer asked only whether the release was manual — so the distinction
     * recorded which code path noticed rather than anything about the transition.
     */
    record Expired() implements UndeportCause {

        @Override
        public @Nullable UUID operator() {
            return null;
        }

        @Override
        public boolean manual() {
            return false;
        }

        @Override
        public @NotNull String label() {
            return "expiry";
        }
    }
}
