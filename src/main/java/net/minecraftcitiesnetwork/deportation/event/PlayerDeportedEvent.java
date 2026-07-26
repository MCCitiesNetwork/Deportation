package net.minecraftcitiesnetwork.deportation.event;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Fired after a deportation has been committed — the row is written, the cache is updated, the
 * LibertyBans mute and LuckPerms membership have been dealt with — for both a new deportation and an
 * amendment to an existing one.
 *
 * <p>Deliberately <strong>not</strong> {@code Cancellable}. The service reaches this point from
 * asynchronous work, so the event is dispatched by hopping onto the main thread; a veto would arrive
 * after the deportation had already been persisted, which is worse than no veto at all. A
 * cancellable event would have to be fired synchronously from the caller's thread, which is exactly
 * what this design removes.
 *
 * <p>Always fired on the server main thread, so handlers may use the Bukkit API freely.
 *
 * <p>This is the mechanism the player's own "you have been deported" notification travels over: all
 * player-facing messaging lives in one listener driven by this event, rather than being re-written
 * at each call site (which is how the three release paths drifted apart in the first place).
 */
public class PlayerDeportedEvent extends Event {

    private static final HandlerList handlers = new HandlerList();

    private final DeportedPlayer record;
    private final boolean updated;

    /**
     * @param record  the deportation exactly as it was persisted
     * @param updated {@code true} if an existing deportation was amended, {@code false} for a new
     *                one
     */
    public PlayerDeportedEvent(@NotNull DeportedPlayer record, boolean updated) {
        this.record = Objects.requireNonNull(record, "record");
        this.updated = updated;
    }

    /** @return the deportation record, the authoritative source for every other getter here */
    public @NotNull DeportedPlayer getRecord() {
        return this.record;
    }

    /** @return the deported player's UUID */
    public @NotNull UUID getUniqueId() {
        return this.record.uuid();
    }

    /**
     * @return the deported player's last known name, or {@link DeportedPlayer#UNKNOWN_NAME}. Taken
     *         from the record rather than from {@code OfflinePlayer#getName()}, which can block the
     *         main thread on a Mojang profile lookup.
     */
    public @NotNull String getPlayerName() {
        return this.record.playerName();
    }

    /** @return the deported player. Cheap: resolving an {@code OfflinePlayer} by UUID does no I/O. */
    public @NotNull OfflinePlayer getPlayer() {
        return Bukkit.getOfflinePlayer(this.record.uuid());
    }

    /**
     * @return the staff-supplied reason. Untrusted text: substitute it into messages with
     *         {@code MessageContainer.value(...)}, never {@code Placeholder.parsed}.
     */
    public @NotNull String getReason() {
        return this.record.reason();
    }

    /**
     * @return when the deportation ends, or {@code null} for permanent. No {@code -1} sentinel: the
     *         old {@code getTimeToRelease()} used {@code -1} for "permanent", which a naive
     *         comparison read as "expired in 1970".
     */
    public @Nullable Instant getReleaseAt() {
        return this.record.releaseAt();
    }

    /** @return {@code true} if this deportation never expires on its own */
    public boolean isPermanent() {
        return this.record.isPermanent();
    }

    /** @return {@code true} if an existing deportation was amended rather than newly created */
    public boolean isUpdated() {
        return this.updated;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return handlers;
    }

    public static @NotNull HandlerList getHandlerList() {
        return handlers;
    }
}
