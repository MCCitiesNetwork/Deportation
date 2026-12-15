package com.minecraftcitiesnetwork.deportation.notice;

import com.minecraftcitiesnetwork.deportation.RecordingAudience;
import com.minecraftcitiesnetwork.deportation.localisation.TestMessages;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

class ReminderTaskTest {

    private final RecordingAudience player = new RecordingAudience();
    private int period = 100;
    private final ReminderTask task = new ReminderTask(() -> this.period, () -> List.of(this.player),
            TestMessages.shipped());

    private void tick(int times) {
        for (int tick = 0; tick < times; tick++) {
            this.task.run();
        }
    }

    @Test
    void oneReminderIsSentPerPeriod() {
        tick(99);
        Assertions.assertEquals(List.of(), this.player.received());

        tick(1);
        Assertions.assertEquals(List.of("Hello please click Here to check on how to appeal!"),
                this.player.received());

        tick(100);
        Assertions.assertEquals(2, this.player.received().size());
    }

    @Test
    void aShorterPeriodCountsTheTicksThatAlreadyPassed() {
        tick(50);
        this.period = 40;
        tick(1);
        Assertions.assertEquals(1, this.player.received().size());

        tick(39);
        Assertions.assertEquals(1, this.player.received().size());
        tick(1);
        Assertions.assertEquals(2, this.player.received().size());
    }
}
