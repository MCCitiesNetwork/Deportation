package net.minecraftcitiesnetwork.deportation.luckperms;

import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

/** Tries a change that {@link GroupResult#FAILED} once more, because that is usually temporary. */
public final class RetryingGroups implements DeportationGroups {

    private final DeportationGroups groups;
    private final Executor later;

    /** @param later waits a moment, then runs the second try */
    public RetryingGroups(@NotNull DeportationGroups groups, @NotNull Executor later) {
        this.groups = Objects.requireNonNull(groups, "groups");
        this.later = Objects.requireNonNull(later, "later");
    }

    @Override
    public @NotNull CompletableFuture<GroupResult> addToGroup(@NotNull UUID playerUuid, @NotNull String groupName) {
        return twice(() -> this.groups.addToGroup(playerUuid, groupName));
    }

    @Override
    public @NotNull CompletableFuture<GroupResult> removeFromGroup(@NotNull UUID playerUuid,
                                                                   @NotNull String groupName) {
        return twice(() -> this.groups.removeFromGroup(playerUuid, groupName));
    }

    private @NotNull CompletableFuture<GroupResult> twice(@NotNull Supplier<CompletableFuture<GroupResult>> change) {
        return change.get().thenCompose(result -> result != GroupResult.FAILED
                ? CompletableFuture.completedFuture(result)
                : CompletableFuture.supplyAsync(change, this.later).thenCompose(Function.identity()));
    }
}
