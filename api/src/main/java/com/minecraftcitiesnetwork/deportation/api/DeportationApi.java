package com.minecraftcitiesnetwork.deportation.api;

import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.UUID;

/**
 * What another plugin may ask Deportation. Look it up through Bukkit's services manager once Deportation has
 * enabled:
 *
 * <pre>{@code
 * DeportationApi deportations = Bukkit.getServicesManager().load(DeportationApi.class);
 * }</pre>
 *
 * <p>Both methods answer from memory: they may be called from any thread, never block and never touch the database.
 * What they report is what this server knows, which includes what other servers on the same database did up to a
 * few seconds ago.
 *
 * <p>To hear about changes, listen to {@link com.minecraftcitiesnetwork.deportation.api.event.PlayerDeportedEvent}
 * and {@link com.minecraftcitiesnetwork.deportation.api.event.PlayerUndeportedEvent}.
 */
public interface DeportationApi {

    /**
     * @return whether the player is deported now. A deportation whose end has passed no longer counts, even in the
     *         seconds before it is released and {@code PlayerUndeportedEvent} fires.
     */
    boolean isDeported(@NotNull UUID player);

    /**
     * @return the player's deportation, or empty when {@link #isDeported(UUID)} is {@code false}
     */
    @NotNull Optional<Deportation> deportation(@NotNull UUID player);
}
