package net.minecraftcitiesnetwork.deportation.util;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;

/**
 * Static utility class for rendering a {@link Duration} as a human-readable string.
 *
 * <p>This class is purely mechanical: it turns a number of seconds into digits and unit suffixes
 * and does nothing else. It deliberately contains no user-facing vocabulary — no "Permanent",
 * no "Expired", no "N/A" — because those are localisable messages that belong in the plugin's
 * language file, not hard-coded in a formatting helper. Callers decide what to say when there is
 * no duration to render.</p>
 *
 * <p>Sub-second precision is discarded: only whole seconds are rendered.</p>
 *
 * @see DurationParserUtil
 */
public final class DurationFormatter {

    private DurationFormatter() {
        throw new AssertionError("Utility class");
    }

    /**
     * Formats a duration as a spaced, human-readable string (e.g. {@code "3d 2h 15m 30s"}).
     *
     * <p>Zero-valued components are omitted, so {@code Duration.ofHours(2)} renders as
     * {@code "2h"} rather than {@code "0d 2h 0m 0s"}. A zero duration renders as {@code "0s"}.</p>
     *
     * @param duration the duration to format
     * @return the formatted duration, never empty
     */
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
