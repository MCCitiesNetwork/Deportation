package com.minecraftcitiesnetwork.deportation.event;

import com.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired on the main thread after a player has been deported, or an existing deportation was amended, and the mute
 * and the group have been dealt with. Both servers of a shared database fire it.
 *
 * <p>Not cancellable: the deportation has already been stored by then.
 */
public class PlayerDeportedEvent extends DeportationEvent {

    private static final HandlerList handlers = new HandlerList();

    private final boolean updated;

    /** @param updated whether an existing deportation was amended */
    public PlayerDeportedEvent(@NotNull DeportedPlayer record, boolean updated) {
        super(record);
        this.updated = updated;
    }

    /** @return the deportation as it was stored */
    public @NotNull DeportedPlayer getRecord() {
        return deportation();
    }

    public boolean isPermanent() {
        return deportation().isPermanent();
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
