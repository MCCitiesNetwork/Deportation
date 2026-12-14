package net.minecraftcitiesnetwork.deportation.luckperms;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.model.data.DataMutateResult;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.minecraftcitiesnetwork.deportation.IntegrationUnavailableException;
import net.minecraftcitiesnetwork.deportation.concurrent.Throwables;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Moves deported players in and out of the deportation group with LuckPerms. */
public final class LuckPermsIntegration implements DeportationGroups {

    private final LuckPerms api;
    private final Logger logger;

    private LuckPermsIntegration(@NotNull LuckPerms api, @NotNull Logger logger) {
        this.api = api;
        this.logger = logger;
    }

    /** @throws IntegrationUnavailableException if LuckPerms is not loaded */
    public static @NotNull LuckPermsIntegration connect(@NotNull Logger logger) throws IntegrationUnavailableException {
        Objects.requireNonNull(logger, "logger");
        try {
            return new LuckPermsIntegration(LuckPermsProvider.get(), logger);
        } catch (IllegalStateException ex) {
            throw new IntegrationUnavailableException("LuckPerms is not loaded. Deportation moves deported players "
                    + "into a LuckPerms group and cannot run without it.", ex);
        }
    }

    @Override
    public @NotNull CompletableFuture<GroupResult> addToGroup(@NotNull UUID playerUuid, @NotNull String groupName) {
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(groupName, "groupName");
        if (!this.api.getGroupManager().isLoaded(groupName)) {
            return CompletableFuture.completedFuture(GroupResult.GROUP_MISSING);
        }
        InheritanceNode node = InheritanceNode.builder(groupName)
                .context(ImmutableContextSet.empty())
                .build();
        // modifyUser loads the user, applies the change and saves. It reports nothing back, so the change
        // hands its own result out; none at all means the user could not be loaded.
        AtomicReference<DataMutateResult> outcome = new AtomicReference<>();
        return this.api.getUserManager()
                .modifyUser(playerUuid, user -> outcome.set(user.data().add(node)))
                .thenApply(ignored -> {
                    DataMutateResult result = outcome.get();
                    if (result == DataMutateResult.SUCCESS || result == DataMutateResult.FAIL_ALREADY_HAS) {
                        return GroupResult.APPLIED;
                    }
                    this.logger.warning("LuckPerms did not add " + playerUuid + " to group '" + groupName + "': "
                            + (result == null ? "the player could not be loaded" : result));
                    return GroupResult.FAILED;
                })
                .exceptionally(ex -> failure(ex, "add " + playerUuid + " to", groupName));
    }

    @Override
    public @NotNull CompletableFuture<GroupResult> removeFromGroup(@NotNull UUID playerUuid,
                                                                   @NotNull String groupName) {
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(groupName, "groupName");
        return this.api.getUserManager()
                .modifyUser(playerUuid, user -> user.data().clear(NodeType.INHERITANCE.predicate(
                        node -> node.getGroupName().equalsIgnoreCase(groupName))))
                .thenApply(ignored -> GroupResult.APPLIED)
                .exceptionally(ex -> failure(ex, "remove " + playerUuid + " from", groupName));
    }

    private @NotNull GroupResult failure(@NotNull Throwable ex, @NotNull String action, @NotNull String groupName) {
        this.logger.log(Level.SEVERE, "LuckPerms could not " + action + " group '" + groupName + "'",
                Throwables.unwrap(ex));
        return GroupResult.FAILED;
    }
}
