package net.minecraftcitiesnetwork.deportation.event;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.service.UndeportCause;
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
 * Fired after a deportation has been released, whatever ended it: a staff member's
 * {@code /undeport}, the expiration task, or a join that revealed an expiry which happened while the
 * player was offline.
 *
 * <p>The old {@code boolean expired} constructor parameter is now an {@link UndeportCause}, because
 * a boolean could not tell "expired while online" from "expired while offline" — and the offline
 * path was the one that silently skipped ending the mute, removing the group and firing this event
 * at all. {@link #isExpired()} is retained as a convenience so existing handlers keep working.
 *
 * <p>Deliberately <strong>not</strong> {@code Cancellable}, for the same reason as
 * {@link PlayerDeportedEvent}: it is dispatched from asynchronous work by hopping onto the main
 * thread, after the release has been committed, so there is nothing left to veto.
 *
 * <p>Always fired on the server main thread, so handlers may use the Bukkit API freely.
 */
public class PlayerUndeportedEvent extends Event {

    private static final HandlerList handlers = new HandlerList();

    private final DeportedPlayer previous;
    private final UndeportCause cause;

    /**
     * @param previous the deportation record as it stood immediately before release
     * @param cause    why the deportation ended
     */
    public PlayerUndeportedEvent(@NotNull DeportedPlayer previous, @NotNull UndeportCause cause) {
        this.previous = Objects.requireNonNull(previous, "previous");
        this.cause = Objects.requireNonNull(cause, "cause");
    }

    /** @return the deportation record as it stood immediately before release */
    public @NotNull DeportedPlayer getPreviousRecord() {
        return this.previous;
    }

    /** @return the released player's UUID */
    public @NotNull UUID getUniqueId() {
        return this.previous.uuid();
    }

    /**
     * @return the released player's last known name, or {@link DeportedPlayer#UNKNOWN_NAME}. Taken
     *         from the record rather than from {@code OfflinePlayer#getName()}, which can block the
     *         main thread on a Mojang profile lookup.
     */
    public @NotNull String getPlayerName() {
        return this.previous.playerName();
    }

    /** @return the released player. Cheap: resolving an {@code OfflinePlayer} by UUID does no I/O. */
    public @NotNull OfflinePlayer getPlayer() {
        return Bukkit.getOfflinePlayer(this.previous.uuid());
    }

    /**
     * @return the reason of the deportation that has just ended. Untrusted text: substitute it into
     *         messages with {@code MessageContainer.value(...)}, never {@code Placeholder.parsed}.
     */
    public @NotNull String getReason() {
        return this.previous.reason();
    }

    /** @return when the ended deportation was due to expire, or {@code null} if it was permanent */
    public @Nullable Instant getReleaseAt() {
        return this.previous.releaseAt();
    }

    /** @return why the deportation ended */
    public @NotNull UndeportCause getCause() {
        return this.cause;
    }

    /**
     * @return {@code true} if the deportation ran its course, {@code false} if a staff member lifted
     *         it early. Derived from {@link #getCause()}; kept so handlers written against the old
     *         {@code boolean expired} API still compile and still mean the same thing.
     */
    public boolean isExpired() {
        return !this.cause.manual();
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return handlers;
    }

    public static @NotNull HandlerList getHandlerList() {
        return handlers;
    }
}
