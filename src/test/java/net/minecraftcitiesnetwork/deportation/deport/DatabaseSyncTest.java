package net.minecraftcitiesnetwork.deportation.deport;

import net.minecraftcitiesnetwork.deportation.CapturingLogger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

class DatabaseSyncTest {

    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID STRANGER = UUID.randomUUID();
    private static final Duration WAIT = Duration.ofSeconds(5);

    private final CapturingLogger log = new CapturingLogger();
    private final List<UUID> refreshed = new ArrayList<>();
    private boolean reachable = true;
    private final DatabaseSync sync = new DatabaseSync(this::answer, uuid -> {
        this.refreshed.add(uuid);
        return answer();
    }, this.log.logger());

    private CompletableFuture<Void> answer() {
        return this.reachable ? CompletableFuture.completedFuture(null)
                : CompletableFuture.failedFuture(new IllegalStateException("down"));
    }

    @Test
    void anOutageIsLoggedOnceAndSoIsItsEnd() {
        this.reachable = false;
        for (int run = 0; run < 3; run++) {
            this.sync.run().join();
        }
        this.reachable = true;
        for (int run = 0; run < 2; run++) {
            this.sync.run().join();
        }

        Assertions.assertEquals(List.of(Level.SEVERE, Level.INFO), this.log.levels());
    }

    @Test
    void workThatNeedsTheDatabaseWaitsForTheEndOfAnOutage() {
        List<String> done = new ArrayList<>();
        Runnable attempt = () -> this.sync.whileReachable(() -> {
            done.add("done");
            return CompletableFuture.completedFuture(null);
        }).join();

        this.reachable = false;
        this.sync.run().join();
        attempt.run();
        Assertions.assertEquals(List.of(), done);

        this.reachable = true;
        this.sync.run().join();
        attempt.run();
        Assertions.assertEquals(List.of("done"), done);
    }

    @Test
    void aPlayerIsLookedUpBeforeTheyJoin() {
        this.sync.beforeLogin(PLAYER, WAIT);

        Assertions.assertEquals(List.of(PLAYER), this.refreshed);
    }

    @Test
    void aLoginIsNotHeldUpByADatabaseKnownToBeDown() {
        this.reachable = false;
        this.sync.run().join();

        this.sync.beforeLogin(PLAYER, WAIT);
        Assertions.assertEquals(List.of(), this.refreshed);

        this.reachable = true;
        this.sync.run().join();
        this.sync.beforeLogin(PLAYER, WAIT);
        Assertions.assertEquals(List.of(PLAYER), this.refreshed);
    }

    @Test
    void aPlayerWhoseOwnChangeTakesLongIsNoDatabaseOutage() {
        DatabaseSync slow = new DatabaseSync(this::answer, uuid -> {
            this.refreshed.add(uuid);
            return new CompletableFuture<>();
        }, this.log.logger());

        slow.beforeLogin(PLAYER, Duration.ofMillis(1));
        slow.beforeLogin(STRANGER, Duration.ofMillis(1));

        Assertions.assertEquals(List.of(PLAYER, STRANGER), this.refreshed);
        Assertions.assertTrue(this.log.logged(Level.WARNING, PLAYER.toString()), this.log.all());
        Assertions.assertEquals(List.of(Level.WARNING, Level.WARNING), this.log.levels());
    }

    @Test
    void aFailedLookupLetsThePlayerInAndTheNextOneDoesNotWait() {
        this.reachable = false;
        this.sync.beforeLogin(PLAYER, WAIT);

        this.sync.beforeLogin(STRANGER, WAIT);

        Assertions.assertEquals(List.of(PLAYER), this.refreshed);
        Assertions.assertEquals(List.of(Level.SEVERE), this.log.levels());
    }
}
