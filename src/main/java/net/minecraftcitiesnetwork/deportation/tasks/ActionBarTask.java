package net.minecraftcitiesnetwork.deportation.tasks;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * Keeps the deportation notice on the action bar of every online deported player, refreshed often
 * enough that the remaining time visibly counts down.
 *
 * <p>The reason is staff-supplied text and goes into the {@code <reason>} slot through
 * {@link MessageContainer#value(String, String)}; the {@code <time>} slot is an already-built
 * {@link net.kyori.adventure.text.Component} injected with
 * {@link MessageContainer#markup(String, net.kyori.adventure.text.Component)} - see
 * {@link MessageContainer} for why neither may ever be re-parsed.
 *
 * <p>Every action bar is rendered fresh, once per player per tick. A timed deportation's text
 * changes every second anyway, so there is nothing to reuse, and rendering unconditionally means a
 * config reload takes effect on the very next tick with no invalidation logic to get wrong.
 *
 * <p>Main thread only.
 */
public final class ActionBarTask implements Runnable {

    private final Server server;
    private final DeportationService service;
    private final MessageContainer messages;

    /**
     * @param server   the server, for the online player list
     * @param service  the service, for the deportation lookup
     * @param messages the message container; stable across reloads, so holding it is safe
     */
    public ActionBarTask(@NotNull Server server,
                         @NotNull DeportationService service,
                         @NotNull MessageContainer messages) {
        this.server = Objects.requireNonNull(server, "server");
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public void run() {
        Instant now = Instant.now();

        for (Player player : this.server.getOnlinePlayers()) {
            DeportedPlayer record = this.service.get(player.getUniqueId());
            if (record == null) {
                continue;
            }
            player.sendActionBar(this.messages.messageFor(MessageKeys.DEPORTATION_ACTIONBAR,
                    MessageContainer.value("reason", record.reason()),
                    MessageContainer.markup("time",
                            this.messages.remaining(record.releaseAt(), now))));
        }
    }
}
