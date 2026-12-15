package com.minecraftcitiesnetwork.deportation.concurrent;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * Runs asynchronous operations one at a time per key, and those of different keys concurrently.
 *
 * <p>An operation starts only when everything queued before it on the same key has settled, side effects
 * included. Without that a repeated deportation could have its delete land after its insert, which frees a player
 * who stays muted and in the group.
 *
 * <p>Thread-safe. Holds nothing for a key without a pending operation.
 *
 * @param <K> the key operations are serialised on
 */
public final class KeyedSerializer<K> {

    private final ConcurrentMap<K, CompletableFuture<Void>> chains = new ConcurrentHashMap<>();

    /**
     * Queues {@code operation} behind any operation already pending for {@code key}.
     *
     * @param key       the subject to serialise on
     * @param operation supplies the work; invoked only when it reaches the front of the queue
     * @return a future completing with the operation's result, or exceptionally with its failure
     */
    public <T> @NotNull CompletableFuture<T> serialize(@NotNull K key,
                                                       @NotNull Supplier<CompletableFuture<T>> operation) {
        // Never completes exceptionally, so a failed operation does not strand the ones behind it.
        CompletableFuture<Void> tail = new CompletableFuture<>();
        // One atomic step. With a get and a put, two callers could both follow the same predecessor.
        CompletableFuture<Void> previous = this.chains.put(key, tail);
        return (previous == null ? CompletableFuture.<Void>completedFuture(null) : previous)
                .thenCompose(ignored -> operation.get())
                .whenComplete((value, ex) -> {
                    // Only if nothing has queued up behind it in the meantime.
                    this.chains.remove(key, tail);
                    tail.complete(null);
                });
    }

    /** For tests. */
    int activeKeys() {
        return this.chains.size();
    }
}
