package com.minecraftcitiesnetwork.deportation.deport;

import org.bukkit.Server;
import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/** The real {@link ServerActions}. Needs a live server, so the end-to-end tests cover it. */
public final class BukkitServerActions implements ServerActions {

    private final Server server;

    public BukkitServerActions(@NotNull Server server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public void runConsoleCommand(@NotNull String command) {
        this.server.dispatchCommand(this.server.getConsoleSender(), command);
    }

    @Override
    public void callEvent(@NotNull Event event) {
        this.server.getPluginManager().callEvent(event);
    }
}
