package net.minecraftcitiesnetwork.deportation.concurrent;

import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Asynchronous work that must not be cut off when the plugin stops. An executor cannot tell: between two steps it is
 * idle, although the work is waiting for another plugin to answer.
 *
 * <p>Thread-safe. Work that needs the main thread to finish does not belong here, because {@link #finish} blocks it.
 */
public final class WorkInProgress {

    private final Set<CompletableFuture<?>> running = new HashSet<>();
    private boolean closed;

    /** @return the work's own future, or a failed one when {@link #finish} has been called */
    public <T> @NotNull CompletableFuture<T> start(@NotNull Supplier<CompletableFuture<T>> work) {
        CompletableFuture<T> started = new CompletableFuture<>();
        synchronized (this.running) {
            if (this.closed) {
                return CompletableFuture.failedFuture(new RejectedExecutionException("The plugin is stopping"));
            }
            this.running.add(started);
        }
        CompletableFuture.completedFuture(null).thenCompose(ignored -> work.get()).whenComplete((value, ex) -> {
            synchronized (this.running) {
                this.running.remove(started);
            }
            if (ex != null) {
                started.completeExceptionally(ex);
            } else {
                started.complete(value);
            }
        });
        return started;
    }

    /**
     * Refuses new work and waits for what has started.
     *
     * @return whether all of it ended in time, successfully or not
     */
    public boolean finish(@NotNull Duration timeout) throws InterruptedException {
        CompletableFuture<?>[] pending;
        synchronized (this.running) {
            this.closed = true;
            pending = this.running.toArray(CompletableFuture[]::new);
        }
        try {
            CompletableFuture.allOf(pending).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (ExecutionException ex) {
            return true;
        } catch (TimeoutException ex) {
            return false;
        }
    }
}
