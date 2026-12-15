package com.minecraftcitiesnetwork.deportation.api.event;

import com.minecraftcitiesnetwork.deportation.api.Deportation;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.UUID;

class EventsTest {

    private static final Deportation DEPORTATION = new Deportation(UUID.randomUUID(), "Steve", "griefing", null);

    @Test
    void eachEventHasAHandlerListOfItsOwn() {
        Assertions.assertSame(PlayerDeportedEvent.getHandlerList(),
                new PlayerDeportedEvent(DEPORTATION, false).getHandlers());
        Assertions.assertSame(PlayerUndeportedEvent.getHandlerList(),
                new PlayerUndeportedEvent(DEPORTATION, true, null).getHandlers());
        Assertions.assertNotSame(PlayerDeportedEvent.getHandlerList(), PlayerUndeportedEvent.getHandlerList());
    }

    @Test
    void aReleaseByStaffNamesThem() {
        UUID staff = UUID.randomUUID();
        PlayerUndeportedEvent event = new PlayerUndeportedEvent(DEPORTATION, false, staff);
        Assertions.assertEquals(staff, event.operator());
        Assertions.assertFalse(event.expired());
        Assertions.assertEquals(DEPORTATION, event.previous());
    }

    @Test
    void anExpiryHasNobodyToName() {
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new PlayerUndeportedEvent(DEPORTATION, true, UUID.randomUUID()));
    }
}
