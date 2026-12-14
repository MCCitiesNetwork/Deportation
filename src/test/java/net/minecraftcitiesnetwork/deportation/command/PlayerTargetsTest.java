package net.minecraftcitiesnetwork.deportation.command;

import net.minecraftcitiesnetwork.deportation.CapturingLogger;
import net.minecraftcitiesnetwork.deportation.RecordingAudience;
import net.minecraftcitiesnetwork.deportation.command.PlayerTargets.Target;
import net.minecraftcitiesnetwork.deportation.localisation.TestMessages;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;

class PlayerTargetsTest {

    private static final UUID UUID_OF_STEVE = UUID.randomUUID();

    private final CapturingLogger log = new CapturingLogger();
    private final List<Target> found = new ArrayList<>();
    private final List<Runnable> lookups = new ArrayList<>();
    private final RecordingAudience sender = new RecordingAudience();

    private static @NotNull OfflinePlayer player(@Nullable String name, boolean online, boolean playedBefore) {
        return (OfflinePlayer) Proxy.newProxyInstance(PlayerTargetsTest.class.getClassLoader(),
                new Class<?>[]{OfflinePlayer.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> UUID_OF_STEVE;
                    case "getName" -> name;
                    case "isOnline" -> online;
                    case "hasPlayedBefore" -> playedBefore;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private @NotNull PlayerTargets targets(@Nullable OfflinePlayer known, @Nullable OfflinePlayer remote) {
        return new PlayerTargets(name -> known, name -> {
            if (remote == null) {
                throw new IllegalStateException("Mojang is down");
            }
            return remote;
        }, this.lookups::add, Runnable::run, TestMessages.shipped(), this.log.logger());
    }

    private @NotNull CompletableFuture<Void> run(@NotNull PlayerTargets targets, @NotNull String name) {
        return targets.run(this.sender, name, "/deport", target -> {
            this.found.add(target);
            return CompletableFuture.completedFuture(null);
        });
    }

    @Test
    void aPlayerWhoIsOnlineNeedsNoLookup() {
        run(targets(player("Steve", true, false), null), "steve").join();

        Assertions.assertEquals(List.of(new Target(UUID_OF_STEVE, "Steve")), this.found);
        Assertions.assertEquals(List.of(), this.lookups);
    }

    @Test
    void anybodyElseIsLookedUpOffTheMainThread() {
        CompletableFuture<Void> done = run(targets(null, player(null, false, true)), "steve");
        Assertions.assertFalse(done.isDone());
        Assertions.assertEquals(1, this.lookups.size());

        this.lookups.getFirst().run();

        done.join();
        Assertions.assertEquals(List.of(new Target(UUID_OF_STEVE, "steve")), this.found);
    }

    @Test
    void theFileOfAKnownOfflinePlayerIsReadOffTheMainThread() {
        CompletableFuture<Void> done = run(targets(player("Steve", false, true), null), "steve");
        Assertions.assertFalse(done.isDone());

        this.lookups.getFirst().run();

        done.join();
        Assertions.assertEquals(List.of(new Target(UUID_OF_STEVE, "Steve")), this.found);
    }

    @Test
    void aNameThatNeverPlayedIsRefused() {
        CompletableFuture<Void> done = run(targets(player("Steve", false, false), null), "steve");
        this.lookups.getFirst().run();
        done.join();

        Assertions.assertEquals(List.of(), this.found);
        Assertions.assertEquals(1, this.sender.received().size());
        Assertions.assertTrue(this.sender.received().getFirst().contains("steve"), this.sender.received().getFirst());
    }

    @Test
    void aNameLongerThanMinecraftAllowsIsRefusedWithoutALookup() {
        run(targets(null, player("Steve", true, true)), "a".repeat(17)).join();
        Assertions.assertEquals(1, this.sender.received().size());
        Assertions.assertEquals(List.of(), this.lookups);

        run(targets(null, player("Steve", true, true)), "a".repeat(16));
        Assertions.assertEquals(1, this.lookups.size());
    }

    @Test
    void aFailurePointsAtTheLogAndSaysNothingElse() {
        CompletableFuture<Void> done = run(targets(null, null), "steve");
        this.lookups.getFirst().run();
        done.join();

        Assertions.assertEquals(List.of("Something went wrong: an internal error. Check the server log."),
                this.sender.received());
        Assertions.assertTrue(this.log.logged(Level.SEVERE, "/deport failed for steve"), this.log.all());
    }

    @Test
    void aCommandThatFailsIsReportedToo() {
        targets(player("Steve", true, true), null).run(this.sender, "steve", "/undeport",
                target -> CompletableFuture.failedFuture(new IllegalStateException("broken"))).join();

        Assertions.assertEquals(1, this.sender.received().size());
        Assertions.assertTrue(this.log.logged(Level.SEVERE, "/undeport failed for steve"), this.log.all());
    }
}
