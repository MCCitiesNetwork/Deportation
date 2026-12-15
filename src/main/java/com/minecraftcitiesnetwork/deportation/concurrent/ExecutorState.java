package com.minecraftcitiesnetwork.deportation.concurrent;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * The executors the plugin works on.
 *
 * @param mainThreadExec the server's main thread, for the Bukkit API and event dispatch
 * @param dbExec         the plugin's own pool, for blocking database and file work
 */
public record ExecutorState(@NotNull Executor mainThreadExec,
                            @NotNull ExecutorService dbExec) {

    /** Also the most database sessions that are open at once; the connection pool would allow ten. */
    private static final int DB_THREADS = 4;

    private static final int DRAIN_TIMEOUT_SECONDS = 15;
    private static final int FORCE_TIMEOUT_SECONDS = 5;

    public ExecutorState {
        Objects.requireNonNull(mainThreadExec, "mainThreadExec");
        Objects.requireNonNull(dbExec, "dbExec");
    }

    /**
     * The pool's threads carry the plugin's classloader as their context classloader. They would inherit the
     * server's, which cannot see the relocated database driver.
     *
     * @return a new state, for the caller to {@link #shutdown(Logger)}
     */
    public static @NotNull ExecutorState create(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        ClassLoader pluginClassLoader = plugin.getClass().getClassLoader();
        ThreadFactory named = Thread.ofPlatform().name("Deportation-DB-", 1).factory();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = named.newThread(runnable);
            thread.setContextClassLoader(pluginClassLoader);
            return thread;
        };
        return new ExecutorState(
                plugin.getServer().getScheduler().getMainThreadExecutor(plugin),
                Executors.newFixedThreadPool(DB_THREADS, threadFactory)
        );
    }

    /**
     * Stops the pool after the work that is already queued has run. Close the connection pool only after this
     * returns.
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
