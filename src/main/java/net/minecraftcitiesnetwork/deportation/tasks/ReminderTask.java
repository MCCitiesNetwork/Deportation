package net.minecraftcitiesnetwork.deportation.tasks;

import net.kyori.adventure.text.Component;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * Periodically reminds every online deported player how to appeal.
 *
 * <p>Runs on the main thread. It only reads the deported set and sends chat messages - there is no
 * database work left in it - so there is nothing to gain from an async thread, and running
 * synchronously removes the question of whether {@code Server#getOnlinePlayers()} is safe to touch
 * from a scheduler pool.
 *
 * <p>Iterates the online players and asks whether each is deported, rather than iterating the
 * deportation cache. Not because the online list is smaller - it usually is not - but because this
 * task needs a {@code Player} for every recipient anyway, so walking the cache would just add a
 * lookup per entry and discard the offline majority.
 *
 * <p>The reminder is a fixed template with no placeholders, so it is rendered once per sweep and the
 * same {@link Component} is sent to everyone. It is deliberately not cached across sweeps - once
 * every five minutes by default, one MiniMessage parse is free, and re-rendering means a config
 * reload takes effect on the very next sweep with no invalidation logic.
 */
public final class ReminderTask implements Runnable {

    private final Server server;
    private final DeportationService service;
    private final MessageContainer messages;

    /**
     * @param server   the server, for the online player list
     * @param service  the service, for the deportation lookup
     * @param messages the message container; stable across reloads, so holding it is safe
     */
    public ReminderTask(@NotNull Server server,
                        @NotNull DeportationService service,
                        @NotNull MessageContainer messages) {
        this.server = Objects.requireNonNull(server, "server");
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public void run() {
        Component reminder = null;
        for (Player player : this.server.getOnlinePlayers()) {
            if (!this.service.isDeported(player.getUniqueId())) {
                continue;
            }
            if (reminder == null) {
                reminder = this.messages.messageFor(MessageKeys.REMINDER_MESSAGE);
            }
            player.sendMessage(reminder);
        }
    }
}
