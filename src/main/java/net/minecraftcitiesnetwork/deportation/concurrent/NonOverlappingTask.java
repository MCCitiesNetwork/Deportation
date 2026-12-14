package net.minecraftcitiesnetwork.deportation.concurrent;

import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Starts asynchronous work from a repeating timer, skipping a turn while the work of an earlier one is still
 * going. The timer alone cannot tell: it sees the work started, not finished.
 */
public final class NonOverlappingTask implements Runnable {

    private final Supplier<? extends CompletableFuture<?>> work;
    private CompletableFuture<?> last = CompletableFuture.completedFuture(null);

    /** @param work reports its own failures */
    public NonOverlappingTask(@NotNull Supplier<? extends CompletableFuture<?>> work) {
        this.work = Objects.requireNonNull(work, "work");
    }

    @Override
    public synchronized void run() {
        if (this.last.isDone()) {
            this.last = this.work.get();
        }
    }
}
