package com.minecraftcitiesnetwork.deportation.deport;

import com.minecraftcitiesnetwork.deportation.command.CommandFailures;
import com.minecraftcitiesnetwork.deportation.command.PlayerTargets;
import com.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/** {@code /undeport <player>}. */
public final class UnDeportCommand {

    private static final String PERMISSION = "deportation.undeport";

    private final DeportationService service;
    private final PlayerTargets targets;
    private final MessageContainer messages;
    private final DeportReplies replies;

    public UnDeportCommand(@NotNull DeportationService service, @NotNull PlayerTargets targets,
                           @NotNull MessageContainer messages) {
        this.service = Objects.requireNonNull(service, "service");
        this.targets = Objects.requireNonNull(targets, "targets");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.replies = new DeportReplies(messages);
    }

    public void register(@NotNull CommandManager<Source> manager) {
        manager.command(manager.commandBuilder("undeport")
                .permission(PERMISSION)
                .required(PlayerTargets.argument())
                .handler(this::handle));
    }

    private void handle(@NotNull CommandContext<Source> context) {
        CommandSender sender = context.sender().source();
        UndeportCause cause = new UndeportCause.Manual(
                sender instanceof Player player ? player.getUniqueId() : null);
        this.targets.run(sender, context.get("player"), "/undeport", target ->
                this.service.undeport(target.uuid(), cause).thenAccept(result -> {
                    switch (result) {
                        case UndeportResult.Success success -> {
                            sender.sendMessage(this.messages.messageFor(MessageKeys.PLAYER_UNDEPORTED,
                                    MessageContainer.value("player", target.name())));
                            this.replies.warnings(success.warnings()).forEach(sender::sendMessage);
                        }
                        case UndeportResult.NotDeported ignored -> sender.sendMessage(
                                this.messages.messageFor(MessageKeys.PLAYER_NOT_DEPORTED,
                                        MessageContainer.value("player", target.name())));
                        case UndeportResult.Error ignored -> CommandFailures.send(sender, this.messages);
                    }
                }));
    }
}
