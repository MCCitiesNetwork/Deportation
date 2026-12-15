package com.minecraftcitiesnetwork.deportation.visibility;

import com.minecraftcitiesnetwork.deportation.api.event.PlayerDeportedEvent;
import com.minecraftcitiesnetwork.deportation.api.event.PlayerUndeportedEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * Hides a player who is online when they are deported, and reveals one who is released, whichever server did it.
 * First of all handlers, so that the others find the player already hidden or revealed.
 */
public final class VisibilityListener implements Listener {

    private final Plugin plugin;

    public VisibilityListener(@NotNull Plugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeported(@NotNull PlayerDeportedEvent event) {
        Player player = Bukkit.getPlayer(event.deportation().player());
        if (player != null) {
            PlayerVisibility.hideFromAll(this.plugin, player);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUndeported(@NotNull PlayerUndeportedEvent event) {
        Player player = Bukkit.getPlayer(event.previous().player());
        if (player != null) {
            PlayerVisibility.showToAll(this.plugin, player);
        }
    }
}
