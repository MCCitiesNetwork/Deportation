package net.minecraftcitiesnetwork.deportation.commands;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.util.Throwables;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.exception.NoPermissionException;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The handful of decisions every command has to make about an {@link OfflinePlayer} argument, and
 * the terminal failure handler every command needs.
 *
 * <p>Each of these was duplicated across {@code /deport}, {@code /undeport} and {@code /checkdeport}
 * (and, for the target helpers, in the service as well). Duplication of a <em>policy</em> is the
 * problem, not the line count: the two copies of the null-name fallback had drifted, so a player
 * whose {@code getName()} is {@code null} was described one way in {@code /checkdeport}'s status
 * line and another way in its not-found line — two names for one player in one command's output.
 * Policy lives here now, once.
 */
public final class CommandTargets {

    private CommandTargets() {
        throw new AssertionError("Utility class");
    }

    /**
     * The one place the null-name fallback is decided.
     *
     * <p>{@link OfflinePlayer#getName()} is nullable — most often for exactly the players a
     * "not found" branch is about. The fallback is {@link DeportedPlayer#UNKNOWN_NAME}, which is
     * what the data layer already persists for a nameless row and is documented there as the single
     * source of truth. A UUID would be the other defensible choice, but only if <em>every</em> site
     * used it, and the stored record cannot: {@code player_name} is a name column.
     *
     * @param target the command's player argument
     * @return the target's name, never {@code null}
     */
    public static @NotNull String displayName(@NotNull OfflinePlayer target) {
        Objects.requireNonNull(target, "target");
        String name = target.getName();
        return name != null ? name : DeportedPlayer.UNKNOWN_NAME;
    }

    /**
     * The never-played guard.
     *
     * <p>Bukkit resolves an unknown name to a synthesised {@link OfflinePlayer} rather than to
     * {@code null}, so "this player does not exist" has to be asked as "have they ever been here?".
     * The online check is not redundant: {@code hasPlayedBefore()} reads the player data file, which
     * is not written until the player first disconnects.
     *
     * @param target the command's player argument
     * @return {@code true} when there is no such player to act on
     */
    public static boolean neverPlayed(@NotNull OfflinePlayer target) {
        Objects.requireNonNull(target, "target");
        return !target.hasPlayedBefore() && !target.isOnline();
    }

    /**
     * Logs a future's failure against the unwrapped cause.
     *
     * <p>For the sections of a command that have already sent their real output and must not
     * pretend the whole command failed — {@code /checkdeport}'s alts lookup. Returns {@code null} so
     * it can be the whole body of an {@code exceptionally} stage.
     *
     * @param logger  the plugin logger
     * @param ex      the throwable the future reported, wrappers and all
     * @param context what was being attempted, for the log line
     * @return {@code null}, always
     */
    public static @Nullable Void logFailure(@NotNull Logger logger,
                                            @NotNull Throwable ex,
                                            @NotNull String context) {
        logger.log(Level.SEVERE, context, Throwables.unwrap(ex));
        return null;
    }

    /**
     * The terminal safety net for a command's future chain: log the failure and tell the sender
     * something went wrong.
     *
     * <p>Shared rather than copied per command because this is the last thing standing between a
     * bug anywhere in the chain and a sender staring at nothing at all. A hardening applied to one
     * copy and not the others would leave exactly the commands nobody was looking at silent.
     *
     * @param sender   who ran the command
     * @param messages the loaded {@code language.yml}
     * @param logger   the plugin logger
     * @param ex       the throwable the future reported, wrappers and all
     * @param context  what was being attempted, for the log line
     * @return {@code null}, so this can be the whole body of an {@code exceptionally} stage
     */
    public static @Nullable Void reportFailure(@NotNull CommandSender sender,
                                               @NotNull MessageContainer messages,
                                               @NotNull Logger logger,
                                               @NotNull Throwable ex,
                                               @NotNull String context) {
        logFailure(logger, ex, context);
        sender.sendMessage(messages.messageFor(MessageKeys.ERROR,
                MessageContainer.value("message", Throwables.message(ex))));
        return null;
    }

    /**
     * Makes {@code language.yml}'s {@code no-permission} the text a rejected sender actually sees.
     *
     * <p>Cloud owns permission rejection: a command whose {@code permission(...)} test fails never
     * reaches its handler, so no handler can send the message. Without a registered handler Cloud
     * falls back to its own hardcoded English and the operator's translation has no effect anywhere.
     *
     * <p>Call once, after the command manager exists and before (or after — registration order does
     * not matter) the commands are built.
     *
     * @param commandManager the manager the commands are registered on
     * @param messages       the loaded {@code language.yml}
     */
    public static void registerExceptionHandlers(@NotNull CommandManager<Source> commandManager,
                                                 @NotNull MessageContainer messages) {
        Objects.requireNonNull(commandManager, "commandManager");
        Objects.requireNonNull(messages, "messages");
        commandManager.exceptionController().registerHandler(NoPermissionException.class,
                context -> context.context().sender().source()
                        .sendMessage(messages.messageFor(MessageKeys.NO_PERMISSION)));
    }
}
