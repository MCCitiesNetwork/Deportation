package net.minecraftcitiesnetwork.deportation.luckperms;

import org.jetbrains.annotations.NotNull;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Membership of the deportation group.
 *
 * <p>No future completes exceptionally: a failure is logged by the implementation, with its cause, and
 * arrives as {@link GroupResult#FAILED}. They complete on any thread.
 */
public interface DeportationGroups {

    /** Puts the player in the group, in every context. */
    @NotNull CompletableFuture<GroupResult> addToGroup(@NotNull UUID playerUuid, @NotNull String groupName);

    /**
     * Takes the player out of the group, whatever context the membership was granted in. Never
     * {@link GroupResult#GROUP_MISSING}: a membership can outlive its group, and is removed all the same.
     */
    @NotNull CompletableFuture<GroupResult> removeFromGroup(@NotNull UUID playerUuid, @NotNull String groupName);

    enum GroupResult {

        /** The membership is as intended, whether or not it had to change. */
        APPLIED,

        /** There is no such group. Trying again cannot help; the operator has to create it. */
        GROUP_MISSING,

        /** LuckPerms could not load or save the player. Usually temporary, so worth trying again. */
        FAILED
    }
}
