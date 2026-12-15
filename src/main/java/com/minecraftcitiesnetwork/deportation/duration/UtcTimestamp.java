package com.minecraftcitiesnetwork.deportation.duration;

import org.jetbrains.annotations.NotNull;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Writes a moment so that it reads the same to staff in every time zone, and names the zone it uses. */
public final class UtcTimestamp {

    private static final DateTimeFormatter FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private UtcTimestamp() {
    }

    public static @NotNull String format(@NotNull Instant instant) {
        return FORMAT.format(instant);
    }
}
