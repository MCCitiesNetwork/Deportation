package com.minecraftcitiesnetwork.deportation.notice;

import com.minecraftcitiesnetwork.deportation.api.event.PlayerDeportedEvent;
import com.minecraftcitiesnetwork.deportation.api.event.PlayerUndeportedEvent;
import com.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;

import java.time.Instant;
import java.util.Objects;

/**
 * Tells a player that their deportation started, changed or ended. Driven by the plugin's own events, so it
 * holds for every way that can happen, including on another server.
 */
public final class DeportationNotificationListener implements Listener {

    private final MessageContainer messages;

    public DeportationNotificationListener(@NotNull MessageContainer messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @EventHandler
    public void onPlayerDeported(@NotNull PlayerDeportedEvent event) {
        Player player = Bukkit.getPlayer(event.deportation().player());
        if (player != null) {
            player.sendMessage(this.messages.messageFor(MessageKeys.PLAYER_DEPORTED_NOTIFICATION,
                    MessageContainer.value("reason", event.deportation().reason()),
                    MessageContainer.markup("time",
                            this.messages.remaining(event.deportation().releaseAt(), Instant.now()))));
        }
    }

    @EventHandler
    public void onPlayerUndeported(@NotNull PlayerUndeportedEvent event) {
        Player player = Bukkit.getPlayer(event.previous().player());
        if (player != null) {
            player.sendMessage(this.messages.messageFor(event.expired()
                    ? MessageKeys.DEPORTATION_EXPIRED : MessageKeys.DEPORTATION_LIFTED));
        }
    }
}
