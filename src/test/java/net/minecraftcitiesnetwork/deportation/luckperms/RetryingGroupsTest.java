package net.minecraftcitiesnetwork.deportation.luckperms;

import net.minecraftcitiesnetwork.deportation.luckperms.DeportationGroups.GroupResult;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

class RetryingGroupsTest {

    private static final UUID PLAYER = UUID.randomUUID();

    private final Deque<GroupResult> answers = new ArrayDeque<>();
    private final RetryingGroups groups = new RetryingGroups(new DeportationGroups() {
        @Override
        public @NotNull CompletableFuture<GroupResult> addToGroup(@NotNull UUID uuid, @NotNull String group) {
            return CompletableFuture.completedFuture(RetryingGroupsTest.this.answers.remove());
        }

        @Override
        public @NotNull CompletableFuture<GroupResult> removeFromGroup(@NotNull UUID uuid, @NotNull String group) {
            return addToGroup(uuid, group);
        }
    }, Runnable::run);

    @Test
    void aFailureIsTriedOnceMore() {
        this.answers.addAll(List.of(GroupResult.FAILED, GroupResult.APPLIED));
        Assertions.assertEquals(GroupResult.APPLIED, this.groups.addToGroup(PLAYER, "deported").join());

        this.answers.addAll(List.of(GroupResult.FAILED, GroupResult.FAILED, GroupResult.APPLIED));
        Assertions.assertEquals(GroupResult.FAILED, this.groups.removeFromGroup(PLAYER, "deported").join());
        Assertions.assertEquals(1, this.answers.size());
    }

    @Test
    void aMissingGroupIsNotTriedAgain() {
        this.answers.addAll(List.of(GroupResult.GROUP_MISSING, GroupResult.APPLIED));

        Assertions.assertEquals(GroupResult.GROUP_MISSING, this.groups.addToGroup(PLAYER, "deported").join());
    }
}
