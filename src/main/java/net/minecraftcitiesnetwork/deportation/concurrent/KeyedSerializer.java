package net.minecraftcitiesnetwork.deportation.concurrent;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/**
 * Runs asynchronous operations one at a time per key, while leaving different keys fully
 * concurrent.
 *
 * <p>Each key keeps a chain of pending operations. A submitted operation does not start until every
 * operation queued before it on the same key has fully settled — including its side effects, not
 * just its database write. This is what stops two mutations for one subject from interleaving; for
 * deportations it is why a re-deport cannot have its DELETE land after its INSERT and silently
 * un-deport a player who stays muted and stays in the permission group.
 *
 * <p>Ported from realty's {@code RealtyPaperApiImpl#serializeByRegion}. Four details are
 * load-bearing and a reimplementation usually gets at least one wrong:
 * <ol>
 *   <li>The tail installed for a key is a <em>laundered</em> future that never completes
 *       exceptionally, so one failed operation cannot strand every later one for that key.</li>
 *   <li>A single atomic {@code put} both claims the tail and returns the predecessor. A
 *       get-then-put would let two callers observe the same predecessor and run concurrently.</li>
 *   <li>The work is a {@link Supplier}, not an already-started future, so nothing begins before its
 *       turn.</li>
 *   <li>The entry is dropped with the two-argument {@code remove}, so it is only removed if nothing
 *       newer has queued behind it.</li>
 * </ol>
 *
 * <p>Thread-safe. Holds one map entry per key with an operation in flight, and nothing once the
 * chain for that key drains.
 *
 * @param <K> the key operations are serialised on
 */
public final class KeyedSerializer<K> {

    private final ConcurrentMap<K, CompletableFuture<?>> chains = new ConcurrentHashMap<>();

    /**
     * Queues {@code operation} behind any operation already pending for {@code key}.
     *
     * @param key       the subject to serialise on
     * @param operation supplies the work; invoked only when it reaches the front of the queue
     * @return a future completing with the operation's result, or exceptionally with its failure
     */
    public <T> @NotNull CompletableFuture<T> serialize(@NotNull K key,
                                                       @NotNull Supplier<CompletableFuture<T>> operation) {
        CompletableFuture<T> result = new CompletableFuture<>();
        // The tail never completes exceptionally, so one failed operation cannot poison the chain
        // and strand every later operation for this key.
        CompletableFuture<?> newTail = result.handle((value, ex) -> null);
        // A single atomic put both claims the tail and hands us the previous one; a get-then-put
        // would let two callers observe the same predecessor and run concurrently.
        CompletableFuture<?> previousTail = this.chains.put(key, newTail);
        CompletableFuture<?> predecessor =
                previousTail == null ? CompletableFuture.completedFuture(null) : previousTail;
        predecessor.whenComplete((ignoredValue, ignoredEx) -> {
            CompletableFuture<T> op;
            try {
                // A Supplier, not a future: the work must not begin before its turn.
                op = operation.get();
            } catch (Throwable t) {
                result.completeExceptionally(t);
                return;
            }
            op.whenComplete((value, ex) -> {
                if (ex != null) {
                    result.completeExceptionally(ex);
                } else {
                    result.complete(value);
                }
            });
        });
        // Drop the entry once this operation finishes, but only if nothing newer has since been
        // queued behind it (the two-argument remove is atomic).
        result.whenComplete((value, ex) -> this.chains.remove(key, newTail));
        return result;
    }

    /** Number of keys with an operation in flight. Exposed for tests. */
    public int activeKeys() {
        return this.chains.size();
    }
}
