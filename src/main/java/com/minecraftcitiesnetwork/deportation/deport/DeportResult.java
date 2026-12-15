package com.minecraftcitiesnetwork.deportation.deport;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Outcome of {@link DeportationService#deport}. */
public sealed interface DeportResult {

    /**
     * The deportation is stored and in force.
     *
     * @param amended  {@code true} if the player was already deported and only the terms changed
     * @param warnings what the acting staff member must be told, empty when there is nothing to say
     */
    record Success(boolean amended, @NotNull List<DeportWarning> warnings) implements DeportResult {
        public Success {
            warnings = List.copyOf(warnings);
        }
    }

    /** Nothing was stored. The cause is in the server log, and not here because it must not reach chat. */
    record Error() implements DeportResult {
    }
}
