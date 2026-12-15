package com.minecraftcitiesnetwork.deportation.deport;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Something the acting staff member must be told although the deportation or release itself
 * succeeded. The command picks one {@code language.yml} message per case.
 */
public sealed interface DeportWarning {

    /**
     * Mutes issued by somebody else were ended so the deportation mute could be created. Revoking
     * another moderator's mute is an accepted trade-off; doing it silently is not.
     */
    record MutesEnded(@NotNull List<Long> muteIds) implements DeportWarning {
        public MutesEnded {
            muteIds = List.copyOf(muteIds);
        }
    }

    /** No LibertyBans mute records this deportation. */
    record MuteNotCreated() implements DeportWarning {
    }

    /** The existing deportation mute still carries its old reason and end date. */
    record MuteNotUpdated(long muteId) implements DeportWarning {
    }

    /** The configured deportation group does not exist in LuckPerms. */
    record GroupMissing(@NotNull String group) implements DeportWarning {
    }

    /** LuckPerms could not add the player to the deportation group. */
    record GroupNotApplied(@NotNull String group) implements DeportWarning {
    }

    /** A deportation ended, but its LibertyBans mute may still be in force. */
    record MuteNotEnded(long muteId) implements DeportWarning {
    }

    /** LuckPerms could not take the player out of the group of a deportation that ended or moved to another group. */
    record GroupNotRemoved(@NotNull String group) implements DeportWarning {
    }
}
