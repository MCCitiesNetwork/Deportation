package net.minecraftcitiesnetwork.deportation.data;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One immutable row of {@code deportation_history}: a permanent record of a single deportation
 * transition.
 *
 * <p>The table is append-only and <strong>never pruned</strong> — an explicit owner decision, so the
 * audit trail survives every undeport, expiry and re-deport. It therefore grows with staff activity
 * for the lifetime of the deployment.
 *
 * <p>Written in the same transaction as the state change it describes (see
 * {@link DeportationRepository#saveWithHistory} and
 * {@link DeportationRepository#deleteWithHistory}), so an audit row can never claim something the
 * state table does not agree with.
 *
 * @param id           auto-increment primary key
 * @param uuid         the deported player
 * @param playerName   the player's name as known at the time, or {@link DeportedPlayer#UNKNOWN_NAME}
 * @param reason       the reason as it stood at the time. Untrusted text: substitute into messages
 *                     via {@code Placeholder.unparsed}.
 * @param eventType    which transition this row records
 * @param operatorUuid the acting staff member, or {@code null} for the console and for an automatic
 *                     expiry (nothing "acted")
 * @param releaseAt    the release time as it stood at the time, or {@code null} for permanent
 * @param occurredAt   when the transition was recorded. Stamped by the database
 *                     ({@code DEFAULT CURRENT_TIMESTAMP}), not by the JVM clock, so the ordering of
 *                     audit rows does not depend on a game server's clock being correct.
 */
public record DeportationHistoryEntry(long id,
                                      @NotNull UUID uuid,
                                      @NotNull String playerName,
                                      @NotNull String reason,
                                      @NotNull HistoryEventType eventType,
                                      @Nullable UUID operatorUuid,
                                      @Nullable Instant releaseAt,
                                      @NotNull Instant occurredAt) {

    public DeportationHistoryEntry {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
