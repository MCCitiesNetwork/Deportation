package net.minecraftcitiesnetwork.deportation;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A plugin that this one depends on is not there. Checked, because the plugin cannot run without it. */
public final class IntegrationUnavailableException extends Exception {

    private static final long serialVersionUID = 1L;

    public IntegrationUnavailableException(@NotNull String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
