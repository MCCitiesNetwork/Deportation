package net.minecraftcitiesnetwork.deportation.data;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * An immutable deportation record, mapping one row of {@code deported_players}.
 *
 * <p>Absence is modelled as {@code null}, never as a {@code -1} sentinel and never as a primitive: a
 * nullable BIGINT read into a {@code long} silently becomes {@code 0}, which a naive expiry check
 * reads as "expired in 1970". Boxed-nullable fields make that impossible.
 *
 * <p>Liveness is deliberately absent: nothing here mirrors whether the player is online, and callers
 * ask Bukkit ({@code player.isOnline()}) instead. Persisted liveness can only be written by the join
 * and quit handlers, so an unclean shutdown strands a row as online forever — which is why V3 dropped
 * the {@code online} column rather than keeping a field nothing read back.
 *
 * @param uuid                    the deported player's unique id (primary key)
 * @param playerName              last known name; persisted so nothing has to call
 *                                {@code Bukkit.getOfflinePlayer(uuid).getName()} on the main
 *                                thread (that can block on a Mojang profile lookup).
 *                                {@link #UNKNOWN_NAME} when the name was never recorded.
 * @param reason                  staff-supplied reason. Treated as untrusted text: always
 *                                substituted into messages via {@code Placeholder.unparsed}.
 * @param releaseAt               when the deportation expires, or {@code null} for permanent
 * @param libertyBansPunishmentId the LibertyBans mute id, or {@code null} if none was created
 *                                (integration absent, or the mute call failed)
 * @param createdAt               when the deportation was first recorded
 */
public record DeportedPlayer(@NotNull UUID uuid,
                             @NotNull String playerName,
                             @NotNull String reason,
                             @Nullable Instant releaseAt,
                             @Nullable Long libertyBansPunishmentId,
                             @NotNull Instant createdAt) {

    /**
     * Placeholder used when {@code player_name} is NULL — rows written before the V2 migration
     * added the column have no name to recover. Applied on read by
     * {@code TypeHandlers.PlayerNameTypeHandler} so this constant is the single source of truth
     * and no SQL literal has to be kept in sync with it.
     */
    public static final String UNKNOWN_NAME = "Unknown";

    public DeportedPlayer {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(playerName, "playerName");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * @return {@code true} when this deportation never expires on its own
     */
    public boolean isPermanent() {
        return this.releaseAt == null;
    }

    /**
     * @param now the instant to compare against; injected rather than read from the clock so this
     *            is testable
     * @return {@code true} only when this deportation has a release time that has passed.
     *         Always {@code false} for a permanent deportation.
     */
    public boolean isExpired(@NotNull Instant now) {
        Objects.requireNonNull(now, "now");
        return this.releaseAt != null && !now.isBefore(this.releaseAt);
    }
}
