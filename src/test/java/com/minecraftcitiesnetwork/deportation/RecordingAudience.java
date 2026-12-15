package com.minecraftcitiesnetwork.deportation;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import com.minecraftcitiesnetwork.deportation.localisation.TestMessages;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Somebody who remembers every message they were sent. */
public final class RecordingAudience implements Audience {

    private final List<String> received = new ArrayList<>();

    @Override
    public void sendMessage(@NotNull Component message) {
        this.received.add(TestMessages.plain(message));
    }

    /** As plain text, oldest first. */
    public @NotNull List<String> received() {
        return this.received;
    }
}
