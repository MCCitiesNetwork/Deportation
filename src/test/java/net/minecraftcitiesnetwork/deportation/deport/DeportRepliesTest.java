package net.minecraftcitiesnetwork.deportation.deport;

import net.minecraftcitiesnetwork.deportation.localisation.TestMessages;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

class DeportRepliesTest {

    private final DeportReplies replies = new DeportReplies(TestMessages.shipped());

    @Test
    void theConfirmationQuotesTheOrderedDurationAndTheLiteralReason() {
        Assertions.assertEquals(
                "You successfully deported the player Griefer with the reason: <red>x for 1h.",
                TestMessages.plain(this.replies.confirmation(false, "Griefer", "<red>x", Duration.ofHours(1))));
        Assertions.assertEquals("Updated deportation for Griefer with new reason: <red>x for permanent",
                TestMessages.plain(this.replies.confirmation(true, "Griefer", "<red>x", null)));
    }

    @Test
    void theConsoleIsNamedFromTheLanguageFile() {
        Assertions.assertEquals("Griefer was deported by Console for: <red>x (permanent)",
                TestMessages.plain(this.replies.staffNotification("Griefer", "<red>x", null, null)));
        Assertions.assertEquals("Griefer was deported by Mod for: <red>x (5m)",
                TestMessages.plain(
                        this.replies.staffNotification("Griefer", "<red>x", Duration.ofMinutes(5), "Mod")));
    }

    @Test
    void everyWarningHasItsOwnLine() {
        Assertions.assertEquals(List.of(
                "Note: this ended mutes issued by other staff: #4, #5. Undeporting will not restore them.",
                "Note: LibertyBans could not create the mute that records this deportation.",
                "Note: LibertyBans mute #7 still has the old reason and end date.",
                "Note: the LuckPerms group jail does not exist, so it was not applied.",
                "Note: LuckPerms could not add the player to the group jail.",
                "Note: LibertyBans mute #7 may still be in force.",
                "Note: LuckPerms could not remove the player from the group jail."),
                this.replies.warnings(List.of(new DeportWarning.MutesEnded(List.of(4L, 5L)),
                        new DeportWarning.MuteNotCreated(), new DeportWarning.MuteNotUpdated(7),
                        new DeportWarning.GroupMissing("jail"), new DeportWarning.GroupNotApplied("jail"),
                        new DeportWarning.MuteNotEnded(7), new DeportWarning.GroupNotRemoved("jail")))
                        .stream().map(TestMessages::plain).toList());
    }
}
