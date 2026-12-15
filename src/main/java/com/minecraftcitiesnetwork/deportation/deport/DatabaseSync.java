package com.minecraftcitiesnetwork.deportation.deport;

import com.minecraftcitiesnetwork.deportation.concurrent.Throwables;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Decides when to look for what other servers sharing the database did: on a timer, and for each player who is
 * about to join.
 *
 * <p>An unreachable database is logged once, and once more when it is back.
 */
public final class DatabaseSync implements Listener {

    /** How long a login may wait for the database. */
    private static final Duration LOGIN_WAIT = Duration.ofSeconds(5);

    private final Supplier<CompletableFuture<Void>> syncAll;
    private final Function<UUID, CompletableFuture<Void>> refresh;
    private final Logger logger;
    private final AtomicBoolean failing = new AtomicBoolean();

    /**
     * @param syncAll normally {@link DeportationService#syncAll}
     * @param refresh normally {@link DeportationService#refresh}
     */
    public DatabaseSync(@NotNull Supplier<CompletableFuture<Void>> syncAll,
                        @NotNull Function<UUID, CompletableFuture<Void>> refresh, @NotNull Logger logger) {
        this.syncAll = Objects.requireNonNull(syncAll, "syncAll");
        this.refresh = Objects.requireNonNull(refresh, "refresh");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** One look at the whole table. @return completes when it is done, never exceptionally */
    public @NotNull CompletableFuture<Void> run() {
        return this.syncAll.get().handle((ignored, ex) -> {
            report(ex);
            return null;
        });
    }

    /**
     * Starts work that needs the database, unless the database is known to be unreachable: every attempt would
     * only fail, and log it.
     */
    public @NotNull CompletableFuture<Void> whileReachable(@NotNull Supplier<CompletableFuture<Void>> work) {
        return this.failing.get() ? CompletableFuture.completedFuture(null) : work.get();
    }

    private void report(@Nullable Throwable failure) {
        if (failure != null && this.failing.compareAndSet(false, true)) {
            this.logger.log(Level.SEVERE, "Could not check the database for deportations made on other servers."
                    + " This server goes by what it already knows and keeps trying; this is logged once.",
                    Throwables.unwrap(failure));
        } else if (failure == null && this.failing.compareAndSet(true, false)) {
            this.logger.info("Checking the database for deportations made on other servers works again.");
        }
    }

    /**
     * Another server may have deported this player seconds ago, and they must not arrive unrestricted. The event
     * has a thread of its own, so waiting here never stalls the server.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerPreLogin(@NotNull AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            beforeLogin(event.getUniqueId(), LOGIN_WAIT);
        }
    }

    void beforeLogin(@NotNull UUID uuid, @NotNull Duration wait) {
        if (this.failing.get()) {
            // Known to be unreachable: waiting would only delay every login by the full timeout.
            return;
        }
        try {
            this.refresh.apply(uuid).get(wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ex) {
            report(ex);
        } catch (TimeoutException ex) {
            // Not necessarily the database: this player's turn may be waiting for LibertyBans or LuckPerms.
            this.logger.warning("Could not check in time whether " + uuid + " was deported on another server. They"
                    + " join with what this server knows, and the next check corrects it.");
        }
    }
}
