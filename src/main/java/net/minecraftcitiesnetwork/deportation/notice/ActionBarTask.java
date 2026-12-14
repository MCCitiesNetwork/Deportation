package net.minecraftcitiesnetwork.deportation.notice;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.deport.DeportationService;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.time.Instant;
import java.util.Objects;

/** Keeps the deportation notice, with its countdown, on each online deported player's action bar. Main thread only. */
public final class ActionBarTask implements Runnable {

    private final Server server;
    private final DeportationService service;
    private final MessageContainer messages;

    public ActionBarTask(@NotNull Server server, @NotNull DeportationService service,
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
            if (record != null) {
                player.sendActionBar(this.messages.messageFor(MessageKeys.DEPORTATION_ACTIONBAR,
                        MessageContainer.value("reason", record.reason()),
                        MessageContainer.markup("time", this.messages.remaining(record.releaseAt(), now))));
            }
        }
    }
}
