package net.minecraftcitiesnetwork.deportation.event;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.deport.UndeportCause;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Fired on the main thread after a deportation has ended, whatever ended it, and the mute and the group have been
 * dealt with. Both servers of a shared database fire it.
 *
 * <p>Not cancellable: the release has already been stored by then.
 */
public class PlayerUndeportedEvent extends DeportationEvent {

    private static final HandlerList handlers = new HandlerList();

    private final UndeportCause cause;

    public PlayerUndeportedEvent(@NotNull DeportedPlayer previous, @NotNull UndeportCause cause) {
        super(previous);
        this.cause = Objects.requireNonNull(cause, "cause");
    }

    /** @return the deportation record as it stood immediately before release */
    public @NotNull DeportedPlayer getPreviousRecord() {
        return deportation();
    }

    public @NotNull UndeportCause getCause() {
        return this.cause;
    }

    /** @return whether the deportation ran its course, rather than being lifted by staff */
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
