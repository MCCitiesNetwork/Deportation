package net.minecraftcitiesnetwork.deportation.concurrent;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Holds the executors used by the plugin.
 *
 * <p>{@code mainThreadExec} runs work back on the server main thread (for Bukkit API calls and
 * event dispatch). {@code dbExec} runs blocking JDBC work off the main thread.
 *
 * @param mainThreadExec executor that dispatches onto the server main thread
 * @param dbExec         pool used for all blocking database work
 */
public record ExecutorState(@NotNull Executor mainThreadExec,
                            @NotNull ExecutorService dbExec) {

    /**
     * Size of the database pool. This is also what bounds MyBatis' {@code PooledDataSource}
     * concurrency, since no separate connection-pool limit is configured: at most this many
     * sessions can be open at once.
     */
    public static final int DB_THREADS = 4;

    /** How long {@link #shutdown(Logger)} lets queued writes drain before forcing termination. */
    public static final int DRAIN_TIMEOUT_SECONDS = 15;

    /** How long {@link #shutdown(Logger)} waits after {@code shutdownNow()}. */
    public static final int FORCE_TIMEOUT_SECONDS = 5;

    public ExecutorState {
        Objects.requireNonNull(mainThreadExec, "mainThreadExec");
        Objects.requireNonNull(dbExec, "dbExec");
    }

    /**
     * Builds the canonical {@code ExecutorState} for a plugin instance.
     *
     * <p>The thread factory sets the <em>plugin</em> classloader as each thread's context
     * classloader. This is mandatory, not cosmetic: the build shades and relocates
     * {@code org.mariadb}, and JDBC driver discovery (which goes through the thread context
     * classloader) fails on threads that inherit the server classloader. Note MyBatis resolves the
     * driver lazily on the first {@code getConnection()}, so this matters on the pool threads and
     * not only where the data source is constructed.
     *
     * @param plugin the owning plugin; supplies the main thread executor and the classloader
     * @return a new executor state; the caller owns it and must call {@link #shutdown(Logger)}
     */
    public static @NotNull ExecutorState create(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        ClassLoader pluginClassLoader = plugin.getClass().getClassLoader();
        AtomicInteger counter = new AtomicInteger(1);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "Deportation-DB-" + counter.getAndIncrement());
            thread.setContextClassLoader(pluginClassLoader);
            return thread;
        };
        return new ExecutorState(
                plugin.getServer().getScheduler().getMainThreadExecutor(plugin),
                Executors.newFixedThreadPool(DB_THREADS, threadFactory)
        );
    }

    /**
     * Shuts the database pool down, <em>draining</em> queued work first.
     *
     * <p>Deliberately calls {@link ExecutorService#shutdown()} (not {@code shutdownNow()}) so that
     * writes which have been queued but not yet started still run. Losing those is exactly the
     * shutdown data-loss bug this helper exists to fix.
     *
     * <p>The caller must close the connection pool only <em>after</em> this method returns —
     * draining requires live connections.
     *
     * @param logger logger for the forced-shutdown warnings
     */
    public void shutdown(@NotNull Logger logger) {
        Objects.requireNonNull(logger, "logger");
        this.dbExec.shutdown();
        try {
            if (!this.dbExec.awaitTermination(DRAIN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                logger.severe("DB writes did not drain in " + DRAIN_TIMEOUT_SECONDS
                        + "s; forcing shutdown");
                this.dbExec.shutdownNow();
                if (!this.dbExec.awaitTermination(FORCE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    logger.severe("DB pool did not terminate after forced shutdown; "
                            + "some writes may have been lost");
                }
            }
        } catch (InterruptedException ex) {
            // Restore the flag so the shutting-down thread still observes the interrupt.
            Thread.currentThread().interrupt();
            logger.severe("Interrupted while draining DB writes; forcing shutdown");
            this.dbExec.shutdownNow();
        }
    }
}
