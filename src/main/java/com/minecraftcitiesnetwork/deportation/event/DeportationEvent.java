package com.minecraftcitiesnetwork.deportation.event;

import com.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Something happened to a deportation. Listen to {@link PlayerDeportedEvent} or {@link PlayerUndeportedEvent}; this
 * one has no handlers of its own.
 */
public abstract class DeportationEvent extends Event {

    private final DeportedPlayer deportation;

    DeportationEvent(@NotNull DeportedPlayer deportation) {
        this.deportation = Objects.requireNonNull(deportation, "deportation");
    }

    final @NotNull DeportedPlayer deportation() {
        return this.deportation;
    }

    public @NotNull UUID getUniqueId() {
        return this.deportation.uuid();
    }

    /** @return the last known name, or "Unknown" for a deportation from before 2.0 */
    public @NotNull String getPlayerName() {
        return Objects.requireNonNullElse(this.deportation.playerName(), "Unknown");
    }

    public @NotNull OfflinePlayer getPlayer() {
        return Bukkit.getOfflinePlayer(this.deportation.uuid());
    }

    /** @return the reason of the deportation, which is untrusted text that staff typed */
    public @NotNull String getReason() {
        return this.deportation.reason();
    }

    /** @return when the deportation ends or was due to end, or {@code null} for permanent */
    public @Nullable Instant getReleaseAt() {
        return this.deportation.releaseAt();
    }
}
