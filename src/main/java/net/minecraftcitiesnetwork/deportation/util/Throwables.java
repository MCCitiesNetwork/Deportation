package net.minecraftcitiesnetwork.deportation.util;

import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * Helpers for reporting failures that arrive through a {@link java.util.concurrent.CompletableFuture}.
 *
 * <p>A future reports its failure wrapped: the stage that threw is buried under a
 * {@link CompletionException} or {@link ExecutionException}. Logging the wrapper produces
 * {@code "java.util.concurrent.CompletionException"} or, once MyBatis has had its turn,
 * {@code "nested exception is java.sql.SQLException"} — neither of which tells an operator
 * anything. {@link #unwrap} digs out the exception that actually failed.
 */
public final class Throwables {

    private Throwables() {
        throw new AssertionError("Utility class");
    }

    /**
     * Returns the underlying cause of a future's failure.
     *
     * <p>Unwraps repeatedly rather than one level: a failure crossing two chained stages arrives
     * doubly wrapped, and a single-level unwrap would surface the inner wrapper instead of the
     * real exception. Only the two future-plumbing wrapper types are unwrapped — an application
     * exception that happens to have a cause is returned as-is, because that cause is part of its
     * meaning rather than plumbing.
     *
     * @param throwable the throwable a future reported
     * @return the innermost non-plumbing throwable; {@code throwable} itself if it is not wrapped
     */
    public static @NotNull Throwable unwrap(@NotNull Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null
                && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    /**
     * Returns a message safe to put in a log line or a typed error result.
     *
     * <p>{@code getMessage()} is nullable — an NPE-derived failure typically has none — and a bare
     * {@code null} in operator-facing text is worse than the word "null".
     *
     * @param throwable the throwable a future reported
     * @return the unwrapped cause's message, never {@code null}
     */
    public static @NotNull String message(@NotNull Throwable throwable) {
        return String.valueOf(unwrap(throwable).getMessage());
    }
}
