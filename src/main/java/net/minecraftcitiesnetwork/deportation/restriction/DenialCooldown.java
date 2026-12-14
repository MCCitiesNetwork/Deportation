package net.minecraftcitiesnetwork.deportation.restriction;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Limits each denial message to one per player per {@link #PERIOD}. Some restricted events fire many
 * times a second, which would otherwise flood the player's own chat.
 * Thread-safe: chat events arrive off the main thread.
 */
public final class DenialCooldown {

    /** Long enough to swallow a held mouse button, short enough that a retry is explained. */
    public static final Duration PERIOD = Duration.ofSeconds(3);

    private final LongSupplier nanoTime;

    /** Nested by player, so {@link #forget} is one removal rather than a scan. */
    private final Map<UUID, Map<String, Long>> lastSent = new ConcurrentHashMap<>();

    /** @param nanoTime the clock, {@code System::nanoTime} in production */
    public DenialCooldown(@NotNull LongSupplier nanoTime) {
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    /**
     * Claims the right to send one message. The window moves only when a message is sent: moving it on
     * every suppressed event would mean a player holding a button was never told anything.
     */
    public boolean tryAcquire(@NotNull UUID player, @NotNull String messageKey) {
        long now = this.nanoTime.getAsLong();
        Map<String, Long> perKey = this.lastSent.computeIfAbsent(player, ignored -> new ConcurrentHashMap<>());
        Long previous = perKey.putIfAbsent(messageKey, now);
        return previous == null
                || (now - previous >= PERIOD.toNanos() && perKey.replace(messageKey, previous, now));
    }

    public void forget(@NotNull UUID player) {
        this.lastSent.remove(player);
    }
}
