package com.minecraftcitiesnetwork.deportation.api.event;

import com.minecraftcitiesnetwork.deportation.api.Deportation;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * A player was deported, or their deportation changed: its reason, or its end, including from timed to permanent
 * and back.
 *
 * <p>Called on the main thread, after the change is stored. Every server that shares the database calls it: the one
 * where staff made the change, and the others within a few seconds of it. Not cancellable.
 */
public class PlayerDeportedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Deportation deportation;
    private final boolean updated;

    /** Called by Deportation only. */
    @ApiStatus.Internal
    public PlayerDeportedEvent(@NotNull Deportation deportation, boolean updated) {
        this.deportation = Objects.requireNonNull(deportation, "deportation");
        this.updated = updated;
    }

    /** @return the deportation as it now stands */
    public @NotNull Deportation deportation() {
        return this.deportation;
    }

    /** @return {@code true} when the player was already deported and this changed it */
    public boolean updated() {
        return this.updated;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static @NotNull HandlerList getHandlerList() {
        return HANDLERS;
    }
}
