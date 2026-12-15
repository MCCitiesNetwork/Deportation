package com.minecraftcitiesnetwork.deportation.api;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A deportation, as it stands.
 *
 * @param player     the deported player
 * @param playerName their name when they were deported, or {@code null} for a deportation from before Deportation
 *                   2.0, which did not store it
 * @param reason     why, as staff typed it: untrusted text, never parse it as markup. Never {@code null}; empty
 *                   when no reason was stored, which only a deportation from before 2.0 can lack.
 * @param releaseAt  when it ends, or {@code null} when it is permanent
 */
public record Deportation(@NotNull UUID player, @Nullable String playerName, @NotNull String reason,
                          @Nullable Instant releaseAt) {

    public Deportation {
        Objects.requireNonNull(player, "player");
        reason = Objects.requireNonNullElse(reason, "");
    }

    /** @return whether it only ends when staff lift it */
    public boolean permanent() {
        return this.releaseAt == null;
    }
}
