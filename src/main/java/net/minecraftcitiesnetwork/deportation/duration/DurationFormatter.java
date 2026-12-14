package net.minecraftcitiesnetwork.deportation.duration;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;

/**
 * Writes a duration as {@code 3d 2h 15m 30s}. Permanent and expired are messages, so
 * {@code MessageContainer} words those.
 */
public final class DurationFormatter {

    private DurationFormatter() {
    }

    /** Leaves out zero units and fractions of a second. Nothing at all is {@code 0s}. */
    public static @NotNull String format(@NotNull Duration duration) {
        long days = duration.toDays();
        long hours = duration.toHoursPart();
        long minutes = duration.toMinutesPart();
        long seconds = duration.toSecondsPart();
        StringBuilder sb = new StringBuilder();
        if (days > 0) {
            sb.append(days).append("d ");
        }
        if (hours > 0) {
            sb.append(hours).append("h ");
        }
        if (minutes > 0) {
            sb.append(minutes).append("m ");
        }
        if (seconds > 0 || sb.isEmpty()) {
            sb.append(seconds).append("s");
        }
        return sb.toString().trim();
    }
}
