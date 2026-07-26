package net.minecraftcitiesnetwork.deportation.listeners;

import net.minecraftcitiesnetwork.deportation.event.PlayerDeportedEvent;
import net.minecraftcitiesnetwork.deportation.event.PlayerUndeportedEvent;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.UndeportCause;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Delivers every message a deported player themselves receives about the start or end of their
 * deportation, driven entirely by the plugin's own post-commit events.
 *
 * <p>This is the structural fix for the drift the audit found. Releasing a deportation happens for
 * three different reasons, and each of the three call sites used to decide for itself what the
 * player was told: {@code /undeport} told them nothing, the expiration task told them their
 * deportation had expired, and the join-expiry path told them nothing while also skipping the mute,
 * the group and the event. Splitting the responsibility the way realty's
 * {@code RegionNotificationListener} does — the actor's command feedback stays in the command, the
 * subject's notification is centralised here and driven by events — makes it impossible for a fourth
 * caller to forget.
 *
 * <p>Both events are fired on the main thread after the change has been committed, so this listener
 * never has to hop threads or guard against a rolled-back deportation.
 */
public final class DeportationNotificationListener implements Listener {

    private final MessageContainer messages;

    public DeportationNotificationListener(@NotNull MessageContainer messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /**
     * Tells the player they have been deported, and for how long. Fired for an amended deportation
     * too, so a player whose reason or expiry changed is told about the change.
     */
    @EventHandler
    public void onPlayerDeported(@NotNull PlayerDeportedEvent event) {
        Player player = online(event.getUniqueId());
        if (player == null) {
            return;
        }
        player.sendMessage(this.messages.messageFor(MessageKeys.PLAYER_DEPORTED_NOTIFICATION,
                // The reason is staff-typed text. `value` is Placeholder.unparsed, so markup a
                // staff member put in a reason is shown literally and never becomes a live tag.
                MessageContainer.value("reason", event.getReason()),
                MessageContainer.markup("time",
                        this.messages.remaining(event.getReleaseAt(), Instant.now()))));
    }

    /**
     * Tells the player their deportation is over. The wording differs by cause; the fact that they
     * are told at all no longer does.
     */
    @EventHandler
    public void onPlayerUndeported(@NotNull PlayerUndeportedEvent event) {
        Player player = online(event.getUniqueId());
        if (player == null) {
            return;
        }
        String key = event.getCause().manual()
                ? MessageKeys.DEPORTATION_LIFTED
                : MessageKeys.DEPORTATION_EXPIRED;
        player.sendMessage(this.messages.messageFor(key));
    }

    private static @Nullable Player online(@NotNull UUID uuid) {
        return Bukkit.getPlayer(uuid);
    }
}
