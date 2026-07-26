package net.minecraftcitiesnetwork.deportation.commands;

import net.kyori.adventure.text.Component;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.DeportResult;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import net.minecraftcitiesnetwork.deportation.util.DurationFormatter;
import net.minecraftcitiesnetwork.deportation.util.DurationParserUtil;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.bukkit.parser.OfflinePlayerParser;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.paper.PaperCommandManager;
import org.incendo.cloud.paper.util.sender.Source;
import org.incendo.cloud.parser.standard.StringParser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@code /deport <player> --reason <reason> [--time <time>]}.
 *
 * <p>The command layer does three things and nothing else: parse arguments, call
 * {@link DeportationService#deport}, and report the outcome to the person who ran it (plus the staff
 * broadcast). Persistence, the LibertyBans mute, the LuckPerms group, the configured commands, the
 * visibility change and the deported player's own notification all live behind the service or on the
 * event it fires.
 *
 * <h2>Placeholders</h2>
 * Every runtime value goes in through {@link MessageContainer#value} or
 * {@link MessageContainer#markup}, so this class does not import {@code Placeholder} at all. The
 * staff-typed reason in particular must never be substituted with {@code Placeholder.parsed}: it is
 * stored and later re-rendered to other staff by the broadcast, the action bar and
 * {@code /checkdeport}, so a reason containing {@code <click:run_command:'/op me'>} would run as the
 * <em>clicking</em> administrator.
 */
public final class DeportCommand {

    private static final String PERMISSION = "deportation.deport";

    private static final String USAGE = "/deport <player> --reason <reason> [--time <time>]";

    /** Shown as {@code <sender>} when the console (or an automated caller) issues the deportation. */
    private static final String CONSOLE_NAME = "Console";

    private final PaperCommandManager.Bootstrapped<Source> commandManager;
    private final DeportationService service;
    private final MessageContainer messages;
    private final Logger logger;

    public DeportCommand(@NotNull PaperCommandManager.Bootstrapped<Source> commandManager,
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
                this.commandManager.commandBuilder("deport")
                        .permission(PERMISSION)
                        .required("player", OfflinePlayerParser.offlinePlayerParser())
                        .flag(this.commandManager.flagBuilder("reason")
                                .withComponent(StringParser.greedyStringParser()))
                        .flag(this.commandManager.flagBuilder("time")
                                .withComponent(StringParser.stringParser()))
                        .handler(this::handleDeport)
        );
    }

    private void handleDeport(@NotNull CommandContext<Source> context) {
        CommandSender sender = context.sender().source();
        OfflinePlayer target = context.get("player");

        String reason = context.flags().<String>getValue("reason").orElse(null);
        if (reason == null || reason.isBlank()) {
            // Cloud flags are optional by construction, so a required flag is enforced here.
            sender.sendMessage(this.messages.messageFor(MessageKeys.SYNTAX_ERROR,
                    MessageContainer.value("syntax", USAGE)));
            return;
        }

        // The duration as the staff member asked for it. Kept for the confirmation message: the
        // stored record only knows a release *instant*, and re-deriving "how long" from it at
        // announce time subtracts however long the deportation took to enact, so `--time 1h` came
        // back as "59m 59s".
        Duration requested;
        String rawTime = context.flags().<String>getValue("time").orElse(null);
        if (rawTime == null || rawTime.isBlank()) {
            // No --time means permanent, exactly as --time perm does.
            requested = null;
        } else {
            try {
                // An empty Optional means permanent (`--time perm`); invalid input throws. The two
                // are distinct outcomes and must not be collapsed onto one sentinel.
                requested = DurationParserUtil.parseAllowingPermanent(rawTime).orElse(null);
            } catch (IllegalArgumentException ex) {
                sender.sendMessage(this.messages.messageFor(MessageKeys.INVALID_TIME_FORMAT));
                return;
            }
        }

        UUID actorId = sender instanceof Player player ? player.getUniqueId() : null;
        String actorName = sender instanceof Player player ? player.getName() : CONSOLE_NAME;

        this.service.deport(sender, target, requested, reason)
                .thenAccept(result -> {
                    switch (result) {
                        case DeportResult.PlayerNotFound notFound -> sender.sendMessage(
                                this.messages.messageFor(MessageKeys.PLAYER_NOT_FOUND,
                                        MessageContainer.value("player", notFound.name())));
                        case DeportResult.Success success -> announce(sender, actorId, actorName,
                                success.record(), requested, success.warning(),
                                MessageKeys.PLAYER_DEPORTED);
                        case DeportResult.Updated updated -> announce(sender, actorId, actorName,
                                updated.record(), requested, updated.warning(),
                                MessageKeys.DEPORTATION_UPDATED);
                        case DeportResult.Error error -> sender.sendMessage(
                                this.messages.messageFor(MessageKeys.ERROR,
                                        MessageContainer.value("message", error.message())));
                    }
                })
                // The service never completes exceptionally, but a bug in the block above would
                // otherwise leave the sender staring at nothing at all.
                .exceptionally(ex -> CommandTargets.reportFailure(sender, this.messages, this.logger,
                        ex, "/deport failed for " + target.getUniqueId()));
    }

    /**
     * Confirms the deportation to the actor, passes on any warning the service produced, and tells
     * the rest of the online staff.
     *
     * @param requested the duration the staff member typed, or {@code null} for permanent. The
     *                  confirmation is rendered from this rather than from the record's remaining
     *                  time, so it reports what was ordered ("deported for 1h") instead of
     *                  whatever is left of it by the time the chain reaches here.
     */
    private void announce(@NotNull CommandSender sender,
                          @Nullable UUID actorId,
                          @NotNull String actorName,
                          @NotNull DeportedPlayer record,
                          @Nullable Duration requested,
                          @Nullable String warning,
                          @NotNull String successKey) {
        Component time = requested == null
                ? this.messages.messageFor(MessageKeys.TIME_PERMANENT)
                : Component.text(DurationFormatter.format(requested));
        sender.sendMessage(this.messages.messageFor(successKey,
                MessageContainer.value("player", record.playerName()),
                MessageContainer.value("reason", record.reason()),
                MessageContainer.markup("time", time)));
        if (warning != null) {
            // A pre-existing LibertyBans mute or a missing LuckPerms group. The deportation stands;
            // staff need to know what was not applied, and the mute ID they can act on.
            sender.sendMessage(this.messages.messageFor(MessageKeys.DEPORT_WARNING,
                    MessageContainer.value("message", warning)));
        }
        broadcastToStaff(actorId, actorName, record, time);
    }

    /**
     * Notifies every other online staff member holding {@link #PERMISSION}.
     *
     * <p>The actor is skipped by <strong>UUID</strong>, never by name: {@link #CONSOLE_NAME} is a
     * display string, and comparing it against {@code staff.getName()} would silently exclude a
     * player legitimately named {@code Console} from every staff broadcast.
     */
    private void broadcastToStaff(@Nullable UUID actorId,
                                  @NotNull String actorName,
                                  @NotNull DeportedPlayer record,
                                  @NotNull Component time) {
        Component message = this.messages.messageFor(MessageKeys.STAFF_DEPORTATION_NOTIFICATION,
                MessageContainer.value("player", record.playerName()),
                MessageContainer.value("sender", actorName),
                MessageContainer.value("reason", record.reason()),
                MessageContainer.markup("time", time));
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (!staff.hasPermission(PERMISSION)) {
                continue;
            }
            if (actorId != null && staff.getUniqueId().equals(actorId)) {
                continue;
            }
            staff.sendMessage(message);
        }
    }
}
