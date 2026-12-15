package com.minecraftcitiesnetwork.deportation.data;

import com.minecraftcitiesnetwork.deportation.api.Deportation;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * An immutable deportation record, mapping one row of {@code deported_players}.
 *
 * <p>Absence is {@code null}, never a sentinel: a {@code 0} release time would read as "expired in 1970".
 *
 * <p>Nothing here says whether the player is online. That is Bukkit's to answer; a stored copy is wrong
 * after every unclean shutdown.
 *
 * @param uuid                    the deported player (primary key)
 * @param playerName              last known name, stored so that nothing needs a blocking profile lookup;
 *                                {@code null} for a row from before version 2.0, which did not record it
 * @param reason                  staff-supplied, untrusted text: substitute it into messages with
 *                                {@code MessageContainer.value}
 * @param releaseAt               when the deportation expires, or {@code null} for permanent
 * @param libertyBansPunishmentId the LibertyBans mute, or {@code null} if none was created
 * @param createdAt               when the player was first deported; an amendment does not move it
 * @param group                   the LuckPerms group this deportation put the player in, or {@code null}
 *                                for a row from before version 2.1, which did not record it
 */
public record DeportedPlayer(@NotNull UUID uuid,
                             @Nullable String playerName,
                             @NotNull String reason,
                             @Nullable Instant releaseAt,
                             @Nullable Long libertyBansPunishmentId,
                             @NotNull Instant createdAt,
                             @Nullable String group) {

    public DeportedPlayer {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(reason, "reason");
        // As precise as the columns, so that a record equals the row it is stored in.
        createdAt = createdAt.truncatedTo(ChronoUnit.SECONDS);
        releaseAt = releaseAt == null ? null : releaseAt.truncatedTo(ChronoUnit.MILLIS);
    }

    /** @return what other plugins see of it, through the API */
    public @NotNull Deportation published() {
        return new Deportation(this.uuid, this.playerName, this.reason, this.releaseAt);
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
