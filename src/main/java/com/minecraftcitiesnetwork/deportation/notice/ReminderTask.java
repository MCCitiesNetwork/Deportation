package com.minecraftcitiesnetwork.deportation.notice;

import net.kyori.adventure.audience.Audience;
import com.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Reminds every online deported player how to appeal. Runs every tick on the main thread and counts to the
 * configured period itself, so a reloaded period applies without rescheduling anything.
 */
public final class ReminderTask implements Runnable {

    private final IntSupplier periodTicks;
    private final Supplier<? extends Iterable<? extends Audience>> deportedOnline;
    private final MessageContainer messages;
    private int elapsedTicks;

    /** @param periodTicks read on every tick */
    public ReminderTask(@NotNull IntSupplier periodTicks,
                        @NotNull Supplier<? extends Iterable<? extends Audience>> deportedOnline,
                        @NotNull MessageContainer messages) {
        this.periodTicks = Objects.requireNonNull(periodTicks, "periodTicks");
        this.deportedOnline = Objects.requireNonNull(deportedOnline, "deportedOnline");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @Override
    public void run() {
        this.elapsedTicks++;
        if (this.elapsedTicks < this.periodTicks.getAsInt()) {
            return;
        }
        this.elapsedTicks = 0;
        for (Audience player : this.deportedOnline.get()) {
            player.sendMessage(this.messages.messageFor(MessageKeys.REMINDER_MESSAGE));
        }
    }
}
