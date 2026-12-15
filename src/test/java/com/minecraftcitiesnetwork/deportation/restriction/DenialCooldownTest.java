package com.minecraftcitiesnetwork.deportation.restriction;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

class DenialCooldownTest {

    private static final long PERIOD = DenialCooldown.PERIOD.toNanos();

    private final UUID player = UUID.randomUUID();
    private final AtomicLong clock = new AtomicLong(-5);
    private final DenialCooldown cooldown = new DenialCooldown(this.clock::get);

    @Test
    void aRepeatIsSuppressedUntilThePeriodHasPassed() {
        Assertions.assertTrue(this.cooldown.tryAcquire(this.player, "a"));
        this.clock.addAndGet(PERIOD - 1);
        Assertions.assertFalse(this.cooldown.tryAcquire(this.player, "a"));
        // The suppressed attempt above must not have pushed the window back.
        this.clock.addAndGet(1);
        Assertions.assertTrue(this.cooldown.tryAcquire(this.player, "a"));
        Assertions.assertFalse(this.cooldown.tryAcquire(this.player, "a"));
    }

    @Test
    void playersAndMessagesDoNotShareAWindow() {
        Assertions.assertTrue(this.cooldown.tryAcquire(this.player, "a"));
        Assertions.assertTrue(this.cooldown.tryAcquire(this.player, "b"));
        Assertions.assertTrue(this.cooldown.tryAcquire(UUID.randomUUID(), "a"));
    }

    @Test
    void aForgottenPlayerStartsAgain() {
        this.cooldown.tryAcquire(this.player, "a");
        this.cooldown.forget(this.player);
        Assertions.assertTrue(this.cooldown.tryAcquire(this.player, "a"));
    }
}
