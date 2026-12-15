package com.minecraftcitiesnetwork.deportation.api;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

class DeportationTest {

    private static final UUID PLAYER = UUID.randomUUID();

    @Test
    void onlyADeportationWithoutAnEndIsPermanent() {
        Assertions.assertTrue(new Deportation(PLAYER, "Steve", "griefing", null).permanent());
        Assertions.assertFalse(new Deportation(PLAYER, "Steve", "griefing", Instant.now()).permanent());
    }

    @Test
    void aMissingReasonIsEmptyRatherThanNull() {
        Assertions.assertEquals("", new Deportation(PLAYER, null, null, null).reason());
    }

    @Test
    void thePlayerIsRequired() {
        Assertions.assertThrows(NullPointerException.class, () -> new Deportation(null, "Steve", "x", null));
    }
}
