package com.minecraftcitiesnetwork.deportation.restriction;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;

class AllowedCommandsTest {

    private static final List<String> ALLOWED = List.of("/history", "Register", " ");

    @Test
    void aListedCommandIsAllowedWithArgumentsCaseAndNamespace() {
        Assertions.assertTrue(AllowedCommands.allows(ALLOWED, "/history Steve"));
        Assertions.assertTrue(AllowedCommands.allows(ALLOWED, "/HISTORY"));
        Assertions.assertTrue(AllowedCommands.allows(ALLOWED, "/libertybans:history Steve"));
        Assertions.assertTrue(AllowedCommands.allows(ALLOWED, "/register a b"));
    }

    @Test
    void aCommandThatOnlyStartsLikeAListedOneIsDenied() {
        Assertions.assertFalse(AllowedCommands.allows(ALLOWED, "/historywipe"));
        Assertions.assertFalse(AllowedCommands.allows(ALLOWED, "/hist"));
    }

    @Test
    void anUnlistedCommandIsDeniedWhateverItsArgumentsSay() {
        Assertions.assertFalse(AllowedCommands.allows(ALLOWED, "/msg Steve history"));
        Assertions.assertFalse(AllowedCommands.allows(ALLOWED, "/msg Steve a:history"));
    }

    @Test
    void blankEntriesAllowNothing() {
        Assertions.assertFalse(AllowedCommands.allows(List.of("", " ", "/"), "/"));
        Assertions.assertFalse(AllowedCommands.allows(List.of("", " ", "/"), "/msg"));
        Assertions.assertFalse(AllowedCommands.allows(List.of(), "/history"));
    }
}
