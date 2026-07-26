package net.minecraftcitiesnetwork.deportation.commands;

import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import net.minecraftcitiesnetwork.deportation.service.UndeportCause;
import net.minecraftcitiesnetwork.deportation.service.UndeportResult;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.bukkit.parser.OfflinePlayerParser;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.paper.PaperCommandManager;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@code /undeport <player>}.
 *
 * <p>All this command does is call
 * {@link DeportationService#undeport}
 * with a {@link UndeportCause.Manual} cause. Closing the LibertyBans mute, removing the LuckPerms group, running
 * the configured {@code undeport-commands}, restoring visibility, firing the event and telling the
 * player are the service's job — and, crucially, are the <em>same</em> job the expiration task and
 * the join-expiry path perform, so the three release paths cannot drift apart.
 *
 * <p>No {@code Placeholder} import: every substituted value goes through
 * {@link MessageContainer#value}, which is {@code Placeholder.unparsed}.
 */
public final class UnDeportCommand {

    private static final String PERMISSION = "deportation.undeport";

    private final PaperCommandManager.Bootstrapped<Source> commandManager;
    private final DeportationService service;
    private final MessageContainer messages;
    private final Logger logger;

    public UnDeportCommand(@NotNull PaperCommandManager.Bootstrapped<Source> commandManager,
                           @NotNull DeportationService service,
                           @NotNull MessageContainer messages,
                           @NotNull Logger logger) {
        this.commandManager = Objects.requireNonNull(commandManager, "commandManager");
        this.service = Objects.requireNonNull(service, "service");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.logger = Objects.requireNonNull(logger, "logger");
        registerCommand();
    }

    private void registerCommand() {
        this.commandManager.command(
                this.commandManager.commandBuilder("undeport")
                        .permission(PERMISSION)
                        .required("player", OfflinePlayerParser.offlinePlayerParser())
                        .handler(this::handleUnDeport)
        );
    }

    private void handleUnDeport(@NotNull CommandContext<Source> context) {
        CommandSender sender = context.sender().source();
        OfflinePlayer target = context.get("player");
        UUID uuid = target.getUniqueId();
        String displayName = CommandTargets.displayName(target);

        if (CommandTargets.neverPlayed(target)) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.PLAYER_NOT_FOUND,
                    MessageContainer.value("player", displayName)));
            return;
        }

        // Manual carries the acting staff member, so the history row records who lifted the
        // deportation (null for the console).
        this.service.undeport(uuid, new UndeportCause.Manual(
                        sender instanceof Player player ? player.getUniqueId() : null))
                .thenAccept(result -> {
                    switch (result) {
                        case UndeportResult.Success success -> sender.sendMessage(
                                this.messages.messageFor(MessageKeys.PLAYER_UNDEPORTED,
                                        MessageContainer.value("player",
                                                success.previous().playerName())));
                        case UndeportResult.NotDeported notDeported -> sender.sendMessage(
                                this.messages.messageFor(MessageKeys.PLAYER_NOT_DEPORTED,
                                        MessageContainer.value("player", displayName)));
                        case UndeportResult.Error error -> sender.sendMessage(
                                this.messages.messageFor(MessageKeys.ERROR,
                                        MessageContainer.value("message", error.message())));
                    }
                })
                .exceptionally(ex -> CommandTargets.reportFailure(sender, this.messages, this.logger,
                        ex, "/undeport failed for " + uuid));
    }
}
