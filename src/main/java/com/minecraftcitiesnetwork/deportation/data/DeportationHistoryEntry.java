package com.minecraftcitiesnetwork.deportation.data;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * What somebody, or the clock, did to a player's deportation: the part of a {@code deportation_history} row that is
 * shown. The table keeps more, for whoever audits it.
 *
 * @param reason       staff-supplied, untrusted text, as it stood then
 * @param operatorUuid who did it, or {@code null} for the console and for an expiry
 * @param occurredAt   by the database's clock
 */
public record DeportationHistoryEntry(@NotNull String reason,
                                      @NotNull HistoryEventType eventType,
                                      @Nullable UUID operatorUuid,
                                      @NotNull Instant occurredAt) {

    public DeportationHistoryEntry {
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
