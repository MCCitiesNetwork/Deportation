package net.minecraftcitiesnetwork.deportation.e2e;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.util.Set;

/** Against the Paper API the plugin compiles with. A live spec repeats it on each server's own. */
class HandlerCoverageTest {

    @Test
    void everySubclassOfARestrictedEventHasItsOwnHandler() throws IOException, URISyntaxException {
        Assertions.assertEquals(Set.of(), HandlerCoverage.missed());
    }
}
