package com.minecraftcitiesnetwork.deportation.deport;

import com.minecraftcitiesnetwork.deportation.api.Deportation;
import com.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

class PublishedDeportationsTest {

    private static final UUID PLAYER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-15T12:00:00Z");

    private final Map<UUID, DeportedPlayer> known = new HashMap<>();
    private final PublishedDeportations api = new PublishedDeportations(this.known::get, () -> NOW);

    private void deported(Instant releaseAt) {
        this.known.put(PLAYER, new DeportedPlayer(PLAYER, "Steve", "griefing", releaseAt, 7L, NOW, "deported"));
    }

    @Test
    void aPlayerNobodyDeportedIsNotDeported() {
        Assertions.assertFalse(this.api.isDeported(PLAYER));
        Assertions.assertEquals(Optional.empty(), this.api.deportation(PLAYER));
    }

    @Test
    void aDeportationIsShownWithoutWhatIsInternal() {
        deported(NOW.plusSeconds(60));

        Assertions.assertTrue(this.api.isDeported(PLAYER));
        Assertions.assertEquals(Optional.of(new Deportation(PLAYER, "Steve", "griefing", NOW.plusSeconds(60))),
                this.api.deportation(PLAYER));
    }

    @Test
    void aDeportationEndsAtItsTimeEvenBeforeItIsReleased() {
        deported(NOW);

        Assertions.assertFalse(this.api.isDeported(PLAYER));
        Assertions.assertEquals(Optional.empty(), this.api.deportation(PLAYER));
    }

    @Test
    void aPermanentOneNeverEnds() {
        deported(null);

        Assertions.assertTrue(this.api.deportation(PLAYER).orElseThrow().permanent());
    }
}
