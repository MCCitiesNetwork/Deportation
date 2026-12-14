package net.minecraftcitiesnetwork.deportation.deport;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Why a deportation ended, and who ended it. The operator is part of the cause, so an expiry cannot be
 * attributed to anybody.
 */
public sealed interface UndeportCause {

    Expired EXPIRED = new Expired();

    /** The staff member who ended it, or {@code null} for the console and for an expiry. */
    @Nullable UUID operator();

    /** {@code true} when a person ended this early rather than it running its course. */
    boolean manual();

    /** @param operator the acting staff member, or {@code null} for the console */
    record Manual(@Nullable UUID operator) implements UndeportCause {

        @Override
        public boolean manual() {
            return true;
        }
    }

    /** The release time passed. */
    record Expired() implements UndeportCause {

        @Override
        public @Nullable UUID operator() {
            return null;
        }

        @Override
        public boolean manual() {
            return false;
        }
    }
}
