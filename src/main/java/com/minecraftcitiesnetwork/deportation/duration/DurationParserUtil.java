package com.minecraftcitiesnetwork.deportation.duration;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses what staff type as a duration: {@code <digits><unit>} segments such as {@code 1d3hr} or
 * {@code 2w5d12h30m10s}, in any casing. The units are {@code s}, {@code m}/{@code min}, {@code h}/{@code hr},
 * {@code d} and {@code w}/{@code wk}.
 *
 * <p>The whole string has to match, so {@code 1h2y} is rejected rather than read as {@code 1h}.
 */
public final class DurationParserUtil {

    private static final Map<String, Long> UNIT_TO_SECONDS = Map.of(
            "s", 1L,
            "m", 60L,
            "min", 60L,
            "h", 60L * 60,
            "hr", 60L * 60,
            "d", 24L * 60 * 60,
            "w", 7L * 24 * 60 * 60,
            "wk", 7L * 24 * 60 * 60);

    private static final Pattern SEGMENT = Pattern.compile("(\\d+)(min|wk|hr|w|d|h|m|s)");
    private static final Pattern WHOLE = Pattern.compile("(?:" + SEGMENT.pattern() + ")+");

    private static final Set<String> PERMANENT_KEYWORDS = Set.of("perm", "permanent");

    /**
     * About a thousand years. More is a typo, and would overflow or turn into a nonsensical release time further
     * down.
     */
    private static final long MAX_TOTAL_SECONDS = Duration.ofDays(365_000).toSeconds();

    private DurationParserUtil() {
    }

    /**
     * @return the parsed duration, always positive
     * @throws IllegalArgumentException for anything else; no other exception escapes
     */
    public static @NotNull Duration parse(@NotNull String input) {
        // Locale.ROOT, because a Turkish default locale would turn MIN into something that is no unit.
        String normalized = input.toLowerCase(Locale.ROOT);
        if (!WHOLE.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Invalid duration format: '" + input + "'");
        }

        long totalSeconds = 0;
        Matcher segment = SEGMENT.matcher(normalized);
        try {
            while (segment.find()) {
                long amount = Long.parseLong(segment.group(1));
                totalSeconds = Math.addExact(totalSeconds,
                        Math.multiplyExact(amount, UNIT_TO_SECONDS.get(segment.group(2))));
            }
        } catch (ArithmeticException | NumberFormatException ex) {
            throw new IllegalArgumentException("Duration is too large: '" + input + "'", ex);
        }
        if (totalSeconds == 0) {
            throw new IllegalArgumentException("Duration must be positive: '" + input + "'");
        }
        if (totalSeconds > MAX_TOTAL_SECONDS) {
            throw new IllegalArgumentException("Duration is too large: '" + input + "'");
        }
        return Duration.ofSeconds(totalSeconds);
    }

    /**
     * Like {@link #parse}, and also accepts {@code perm} and {@code permanent}.
     *
     * @return the duration, or empty for permanent
     * @throws IllegalArgumentException if the input is neither; an invalid input is never reported as permanent
     */
    public static @NotNull Optional<Duration> parseAllowingPermanent(@NotNull String input) {
        if (PERMANENT_KEYWORDS.contains(input.toLowerCase(Locale.ROOT))) {
            return Optional.empty();
        }
        return Optional.of(parse(input));
    }
}
