package net.minecraftcitiesnetwork.deportation.concurrent;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

class WorkInProgressTest {

    private final WorkInProgress work = new WorkInProgress();

    @Test
    void finishingWaitsForWorkThatHasStarted() throws InterruptedException {
        CompletableFuture<String> slow = new CompletableFuture<>();
        CompletableFuture<String> started = this.work.start(() -> slow);
        Assertions.assertFalse(this.work.finish(Duration.ofMillis(1)));

        slow.completeOnTimeout("done", 20, TimeUnit.MILLISECONDS);

        Assertions.assertTrue(this.work.finish(Duration.ofSeconds(10)));
        Assertions.assertEquals("done", started.join());
    }

    @Test
    void nothingStartsAfterFinishing() throws InterruptedException {
        Assertions.assertTrue(this.work.finish(Duration.ofSeconds(10)));

        Assertions.assertTrue(this.work.start(() -> Assertions.fail("started")).isCompletedExceptionally());
    }

    @Test
    void workThatFailsHasEndedToo() throws InterruptedException {
        CompletableFuture<Object> broken = this.work.start(() -> {
            throw new IllegalStateException("broken");
        });

        Assertions.assertTrue(broken.isCompletedExceptionally());
        Assertions.assertTrue(this.work.finish(Duration.ofMillis(1)));
    }
}
