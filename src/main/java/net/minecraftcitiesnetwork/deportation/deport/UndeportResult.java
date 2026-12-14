package net.minecraftcitiesnetwork.deportation.deport;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Outcome of {@link DeportationService#undeport}. */
public sealed interface UndeportResult {

    /**
     * The deportation is over.
     *
     * @param warnings what the acting staff member must be told, empty when there is nothing to say
     */
    record Success(@NotNull List<DeportWarning> warnings) implements UndeportResult {
        public Success {
            warnings = List.copyOf(warnings);
        }
    }

    /**
     * There was nothing to release: no deportation, one that somebody else lifted first, or, for an expiry,
     * one that has been extended.
     */
    record NotDeported() implements UndeportResult {
    }

    /** The release failed and the deportation still stands. The cause is in the server log. */
    record Error() implements UndeportResult {
    }
}
