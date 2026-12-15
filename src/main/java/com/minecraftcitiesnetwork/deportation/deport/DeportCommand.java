package com.minecraftcitiesnetwork.deportation.deport;

import net.kyori.adventure.text.Component;
import com.minecraftcitiesnetwork.deportation.command.CommandFailures;
import com.minecraftcitiesnetwork.deportation.command.PlayerTargets;
import com.minecraftcitiesnetwork.deportation.duration.DurationParserUtil;
import com.minecraftcitiesnetwork.deportation.libertybans.DeportationMutes.Actor;
import com.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.paper.util.sender.Source;
import org.incendo.cloud.parser.flag.CommandFlag;
import org.incendo.cloud.parser.standard.StringParser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;

/** {@code /deport <player> --reason <reason> [--time <time>]}. */
public final class DeportCommand {

    private static final String PERMISSION = "deportation.deport";

    private static final String USAGE = "/deport <player> --reason <reason> [--time <time>]";

    private final DeportationService service;
    private final PlayerTargets targets;
    private final MessageContainer messages;
    private final DeportReplies replies;

    public DeportCommand(@NotNull DeportationService service, @NotNull PlayerTargets targets,
                         @NotNull MessageContainer messages) {
        this.service = Objects.requireNonNull(service, "service");
        this.targets = Objects.requireNonNull(targets, "targets");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.replies = new DeportReplies(messages);
    }

    public void register(@NotNull CommandManager<Source> manager) {
        manager.command(manager.commandBuilder("deport")
                .permission(PERMISSION)
                .required(PlayerTargets.argument())
                .flag(reasonFlag(manager))
                .flag(timeFlag(manager))
                .handler(this::handle));
    }

    /**
     * Flag-yielding, so the reason runs to the next flag. A plain greedy string runs to the end of the
     * line: {@code --reason griefing --time 1h} then stores "griefing --time 1h" as the reason of a
     * <em>permanent</em> deportation.
     */
    static <C> @NotNull CommandFlag<String> reasonFlag(@NotNull CommandManager<C> manager) {
        return manager.flagBuilder("reason")
                .withComponent(StringParser.<C>greedyFlagYieldingStringParser())
                .build();
    }

    static <C> @NotNull CommandFlag<String> timeFlag(@NotNull CommandManager<C> manager) {
        return manager.flagBuilder("time")
                .withComponent(StringParser.<C>stringParser())
                .build();
    }

    private void handle(@NotNull CommandContext<Source> context) {
        CommandSender sender = context.sender().source();
        // Cloud's flags are always optional, so the required one is enforced here.
        String reason = context.flags().<String>getValue("reason").orElse("");
        if (reason.isBlank()) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.SYNTAX_ERROR,
                    MessageContainer.value("syntax", USAGE)));
            return;
        }
        Duration requested;
        try {
            // Null is permanent: no --time at all, an empty one, or --time perm.
            requested = context.flags().<String>getValue("time")
                    .filter(time -> !time.isBlank())
                    .flatMap(DurationParserUtil::parseAllowingPermanent)
                    .orElse(null);
        } catch (IllegalArgumentException ex) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.INVALID_TIME_FORMAT));
            return;
        }

        Actor actor = sender instanceof Player player ? Actor.player(player.getUniqueId()) : Actor.console();
        this.targets.run(sender, context.get("player"), "/deport", target ->
                this.service.deport(actor, target.uuid(), target.name(), requested, reason)
                        .thenAccept(result -> {
                            switch (result) {
                                case DeportResult.Success success -> announce(
                                        sender, target.name(), reason, requested, success);
                                case DeportResult.Error ignored -> CommandFailures.send(sender, this.messages);
                            }
                        }));
    }

    /**
     * Confirms the deportation to whoever ordered it, passes on anything that was not applied as intended,
     * and tells the other staff online.
     */
    private void announce(@NotNull CommandSender sender, @NotNull String playerName,
                          @NotNull String reason, @Nullable Duration requested,
                          @NotNull DeportResult.Success success) {
        sender.sendMessage(this.replies.confirmation(success.amended(), playerName, reason, requested));
        this.replies.warnings(success.warnings()).forEach(sender::sendMessage);

        Component notification = this.replies.staffNotification(playerName, reason, requested,
                sender instanceof Player player ? player.getName() : null);
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (!staff.equals(sender) && staff.hasPermission(PERMISSION)) {
                staff.sendMessage(notification);
            }
        }
    }
}
