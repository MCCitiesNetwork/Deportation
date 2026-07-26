package net.minecraftcitiesnetwork.deportation.luckperms;

import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.model.data.DataMutateResult;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.types.InheritanceNode;
import net.minecraftcitiesnetwork.deportation.util.Throwables;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Bridges Deportation to LuckPerms, moving deported players in and out of the configured
 * deportation group.
 *
 * <h2>Results are typed, not boolean</h2>
 * Both mutating methods return a sealed {@link GroupResult} rather than a bare {@code boolean}. A
 * boolean cannot distinguish "the group does not exist" (an operator misconfiguration that no
 * amount of retrying will fix) from "the user failed to load" (transient), which is how the old
 * call sites ended up blind-retrying once after a one-second delay for every kind of failure. The
 * service layer is expected to switch on the result: only {@link GroupResult.UserLoadFailed} and
 * {@link GroupResult.Error} are worth retrying, and {@link GroupResult.GroupMissing} must be
 * surfaced to the operator instead.
 *
 * <h2>Threading</h2>
 * Every method returns a future and never touches Bukkit. Callbacks run on LuckPerms' own threads.
 */
public final class LuckPermsIntegration {

    /**
     * Thrown by {@link #initialize()} when LuckPerms is not present. Checked, so a caller cannot
     * accidentally ignore it: {@code paper-plugin.yml} declares LuckPerms a required dependency, so
     * the honest response is to log this and self-disable rather than degrade silently on every
     * subsequent call.
     */
    public static final class UnavailableException extends Exception {

        private static final long serialVersionUID = 1L;

        UnavailableException(@NotNull String message, @NotNull Throwable cause) {
            super(message, cause);
        }
    }

    /**
     * Outcome of a group membership change, in the style of the sealed result types in the shared
     * contract.
     */
    public sealed interface GroupResult {

        /**
         * The player is in the intended state and it is saved.
         *
         * <p>Carries no "did anything actually change?" flag: the caller's intent is satisfied
         * either way, and no caller ever asked. Populating one cost {@link #removeFromGroup} a full
         * pre-scan of the user's node collection purely to feed a field nobody read.
         */
        record Success() implements GroupResult {}

        /**
         * The group is not loaded in LuckPerms, i.e. it does not exist. An operator
         * misconfiguration: the configured deportation group has to be created with
         * {@code /lp creategroup}. Retrying will not help.
         *
         * @param groupName the group that is missing
         */
        record GroupMissing(@NotNull String groupName) implements GroupResult {
            public GroupMissing {
                Objects.requireNonNull(groupName, "groupName");
            }
        }

        /**
         * LuckPerms could not load the user's data. Typically transient (storage hiccup), so this
         * is the one outcome worth retrying.
         *
         * @param uuid the player whose data could not be loaded
         */
        record UserLoadFailed(@NotNull UUID uuid) implements GroupResult {
            public UserLoadFailed {
                Objects.requireNonNull(uuid, "uuid");
            }
        }

        /**
         * LuckPerms reported a failure. Already logged at {@link Level#SEVERE} with its stack
         * trace; the message is for staff feedback.
         *
         * @param message the failure text. Untrusted — substitute via {@code Placeholder.unparsed}.
         */
        record Error(@NotNull String message) implements GroupResult {
            public Error {
                Objects.requireNonNull(message, "message");
            }
        }
    }

    private final Logger logger;
    private @Nullable LuckPerms luckPerms;

    /**
     * @param logger the plugin logger, injected so this class does not depend on the plugin class
     */
    public LuckPermsIntegration(@NotNull Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Obtains the LuckPerms API singleton. Idempotent.
     *
     * @throws UnavailableException if LuckPerms is not loaded. The caller is expected to log this
     *                             and disable the plugin.
     */
    public void initialize() throws UnavailableException {
        if (this.luckPerms != null) {
            return;
        }
        try {
            this.luckPerms = LuckPermsProvider.get();
        } catch (IllegalStateException ex) {
            throw new UnavailableException("LuckPerms is not loaded. Deportation moves deported players "
                + "into a LuckPerms group and cannot run without it.", ex);
        }
        this.logger.info("LuckPerms integration initialized.");
    }

    /**
     * Adds the player to {@code groupName} in the global context.
     *
     * @param playerUuid the player to modify
     * @param groupName  the group to add, normally the configured deportation group
     * @return {@link GroupResult.Success}, including when the player was already a member,
     *         otherwise {@link GroupResult.GroupMissing}, {@link GroupResult.UserLoadFailed} or
     *         {@link GroupResult.Error}
     */
    public @NotNull CompletableFuture<GroupResult> addToGroup(@NotNull UUID playerUuid, @NotNull String groupName) {
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(groupName, "groupName");
        LuckPerms api = this.luckPerms;
        if (api == null) {
            return completed(unavailable());
        }
        if (!api.getGroupManager().isLoaded(groupName)) {
            return completed(new GroupResult.GroupMissing(groupName));
        }
        InheritanceNode node = InheritanceNode.builder(groupName)
            .context(ImmutableContextSet.empty())
            .build();
        // modifyUser loads the user itself, applies the action and saves; loading separately first
        // would be a redundant round-trip.
        AtomicReference<DataMutateResult> outcome = new AtomicReference<>();
        return api.getUserManager()
            .modifyUser(playerUuid, (User user) -> outcome.set(user.data().add(node)))
            .thenApply(ignored -> interpretAdd(outcome.get(), playerUuid, groupName))
            .exceptionally(ex -> failure(ex, playerUuid,
                "Failed to add " + playerUuid + " to LuckPerms group '" + groupName + "'"));
    }

    /**
     * Removes every inheritance node naming {@code groupName} from the player, in any context.
     *
     * <p>Contexts are matched loosely on purpose: the group may have been granted by hand with a
     * server or world context, and a deported player must not stay in the deportation group because
     * the contexts did not match exactly.
     *
     * @param playerUuid the player to modify
     * @param groupName  the group to remove
     * @return {@link GroupResult.Success}, including when the player was not a member of the group
     *         at all, otherwise {@link GroupResult.UserLoadFailed} or {@link GroupResult.Error}.
     *         Never {@link GroupResult.GroupMissing} — removing membership of a group that no
     *         longer exists is exactly what a stale inheritance node needs.
     */
    public @NotNull CompletableFuture<GroupResult> removeFromGroup(@NotNull UUID playerUuid, @NotNull String groupName) {
        Objects.requireNonNull(playerUuid, "playerUuid");
        Objects.requireNonNull(groupName, "groupName");
        LuckPerms api = this.luckPerms;
        if (api == null) {
            return completed(unavailable());
        }
        // NodeMap#clear(Predicate) returns void and clearing a predicate that matches nothing is a
        // no-op, so there is nothing to inspect: either way the player ends up out of the group.
        return api.getUserManager()
            .modifyUser(playerUuid, (User user) -> user.data().clear(matches(groupName)))
            .thenApply(ignored -> {
                this.logger.fine(playerUuid + " is not in LuckPerms group '" + groupName + "'.");
                return (GroupResult) new GroupResult.Success();
            })
            .exceptionally(ex -> failure(ex, playerUuid,
                "Failed to remove " + playerUuid + " from LuckPerms group '" + groupName + "'"));
    }

    private @NotNull GroupResult interpretAdd(@Nullable DataMutateResult result,
                                              @NotNull UUID playerUuid,
                                              @NotNull String groupName) {
        if (result == null) {
            // The consumer never ran, so modifyUser could not obtain a user.
            this.logger.warning("LuckPerms did not load user " + playerUuid
                + "; cannot add them to group '" + groupName + "'.");
            return new GroupResult.UserLoadFailed(playerUuid);
        }
        return switch (result) {
            case SUCCESS -> {
                this.logger.fine("Added " + playerUuid + " to LuckPerms group '" + groupName + "'.");
                yield new GroupResult.Success();
            }
            case FAIL_ALREADY_HAS -> {
                this.logger.fine(playerUuid + " is already a member of LuckPerms group '" + groupName + "'.");
                yield new GroupResult.Success();
            }
            default -> {
                this.logger.warning("LuckPerms refused to add " + playerUuid + " to group '" + groupName
                    + "': " + result);
                yield new GroupResult.Error("LuckPerms returned " + result);
            }
        };
    }

    private @NotNull GroupResult failure(@NotNull Throwable ex, @NotNull UUID playerUuid, @NotNull String message) {
        Throwable cause = Throwables.unwrap(ex);
        this.logger.log(Level.SEVERE, message, cause);
        if (cause instanceof NullPointerException) {
            // modifyUser NPEs when the user could not be loaded.
            return new GroupResult.UserLoadFailed(playerUuid);
        }
        return new GroupResult.Error(String.valueOf(cause.getMessage()));
    }

    private static @NotNull Predicate<Node> matches(@NotNull String groupName) {
        return node -> node instanceof InheritanceNode inheritance
            && inheritance.getGroupName().equalsIgnoreCase(groupName);
    }

    private static @NotNull CompletableFuture<GroupResult> completed(@NotNull GroupResult result) {
        return CompletableFuture.completedFuture(result);
    }

    /**
     * Defence in depth only. LuckPerms is a required dependency and {@link #initialize()} fails
     * startup when it is missing, so this is unreachable in normal operation; it exists so a
     * misordered startup produces a logged {@link GroupResult.Error} rather than a
     * {@code NullPointerException} inside an async callback. It is deliberately not its own result
     * variant — a variant no caller can reach still costs every caller an exhaustive-switch branch
     * carrying operator-facing prose no operator will ever read.
     */
    private static @NotNull GroupResult unavailable() {
        return new GroupResult.Error("LuckPerms is unavailable");
    }
}
