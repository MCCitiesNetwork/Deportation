package net.minecraftcitiesnetwork.deportation.command;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.exception.NoPermissionException;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;

/** What somebody sees when their command did not run, or broke. */
public final class CommandFailures {

    private CommandFailures() {
    }

    /**
     * Something broke. It never carries the exception: that text can hold host names, SQL and credentials, and
     * it is in the server log for whoever can act on it.
     */
    public static void send(@NotNull Audience sender, @NotNull MessageContainer messages) {
        Component detail = messages.messageFor(MessageKeys.ERROR_DETAIL);
        sender.sendMessage(messages.messageFor(MessageKeys.ERROR, MessageContainer.markup("message", detail)));
    }

    /** Cloud refuses a command before its handler runs, so only an exception handler can word the refusal. */
    public static void registerNoPermission(@NotNull CommandManager<Source> commandManager,
                                            @NotNull MessageContainer messages) {
        commandManager.exceptionController().registerHandler(NoPermissionException.class,
                context -> context.context().sender().source()
                        .sendMessage(messages.messageFor(MessageKeys.NO_PERMISSION)));
    }
}
