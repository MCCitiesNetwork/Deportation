package com.minecraftcitiesnetwork.deportation.deport;

import org.bukkit.event.Event;
import org.jetbrains.annotations.NotNull;

/** What a transition does to the running server. Main thread only. */
public interface ServerActions {

    void runConsoleCommand(@NotNull String command);

    void callEvent(@NotNull Event event);
}
