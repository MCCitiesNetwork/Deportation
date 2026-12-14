package net.minecraftcitiesnetwork.deportation.concurrent;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Reports failures that arrive through a {@link java.util.concurrent.CompletableFuture}. */
public final class Throwables {

    private Throwables() {
    }

    /**
     * Takes off every {@link CompletionException} and {@link ExecutionException} that a future put around a failure,
     * so that a log line names what went wrong. Any other exception keeps its cause, which is part of its meaning.
     */
    public static @NotNull Throwable unwrap(@NotNull Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
