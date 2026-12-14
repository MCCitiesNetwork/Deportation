package net.minecraftcitiesnetwork.deportation.restriction;

import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;

/** Decides whether a deported player may run a command line. Anything not listed is denied. */
public final class AllowedCommands {

    private AllowedCommands() {
    }

    /**
     * Compares only the command name: exactly, ignoring case and any {@code namespace:} prefix. A
     * prefix test would let {@code history} also allow {@code /historywipe}, and a blank entry allow
     * everything.
     *
     * @param allowed the configured entries, with or without a leading slash
     * @param message the raw {@code /command args...} line
     */
    public static boolean allows(@NotNull List<String> allowed, @NotNull String message) {
        String executed = commandName(message);
        return !executed.isEmpty()
                && allowed.stream().anyMatch(entry -> commandName(entry).equals(executed));
    }

    private static @NotNull String commandName(@NotNull String raw) {
        String trimmed = raw.trim();
        String name = (trimmed.startsWith("/") ? trimmed.substring(1) : trimmed).split("\\s", 2)[0];
        return name.substring(name.indexOf(':') + 1).toLowerCase(Locale.ROOT);
    }
}
