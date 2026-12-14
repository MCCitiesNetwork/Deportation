package net.minecraftcitiesnetwork.deportation.concurrent;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** Starts blocking work on another thread. */
public final class Async {

    private Async() {
    }

    /**
     * Like {@link CompletableFuture#supplyAsync}, for work that throws checked exceptions. Every failure arrives
     * through the future, an executor that refuses the work included, so whatever a caller attached for a failure
     * runs.
     */
    public static <T> @NotNull CompletableFuture<T> call(@NotNull Callable<T> work, @NotNull Executor executor) {
        try {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return work.call();
                } catch (Exception ex) {
                    throw new CompletionException(ex);
                }
            }, executor);
        } catch (RejectedExecutionException ex) {
            return CompletableFuture.failedFuture(ex);
        }
    }
}
