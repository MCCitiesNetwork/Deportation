package com.minecraftcitiesnetwork.deportation.check;

import net.kyori.adventure.text.Component;
import com.minecraftcitiesnetwork.deportation.command.PlayerTargets;
import com.minecraftcitiesnetwork.deportation.data.DeportationHistoryEntry;
import com.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import com.minecraftcitiesnetwork.deportation.data.HistoryEventType;
import com.minecraftcitiesnetwork.deportation.deport.DeportationService;
import com.minecraftcitiesnetwork.deportation.duration.UtcTimestamp;
import com.minecraftcitiesnetwork.deportation.libertybans.LinkedAccounts;
import com.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * {@code /checkdeport <player>}: the current deportation, the most recent history, which is shown for a player
 * who is not deported too, and the player's deported alts.
 */
public final class CheckDeportCommand {

    private static final String PERMISSION = "deportation.check";

    /** This goes to a chat window, and history is never pruned. */
    private static final int HISTORY_LIMIT = 5;

    private final DeportationService service;
    private final LinkedAccounts accounts;
    private final PlayerTargets targets;
    private final MessageContainer messages;

    public CheckDeportCommand(@NotNull DeportationService service, @NotNull LinkedAccounts accounts,
                              @NotNull PlayerTargets targets, @NotNull MessageContainer messages) {
        this.service = Objects.requireNonNull(service, "service");
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.targets = Objects.requireNonNull(targets, "targets");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    public void register(@NotNull CommandManager<Source> manager) {
        manager.command(manager.commandBuilder("checkdeport", "deportcheck", "deportstatus")
                .permission(PERMISSION)
                .required(PlayerTargets.argument())
                .handler(this::handle));
    }

    private void handle(@NotNull CommandContext<Source> context) {
        CommandSender sender = context.sender().source();
        this.targets.run(sender, context.get("player"), "/checkdeport", target -> check(sender, target));
    }

    private @NotNull CompletableFuture<?> check(@NotNull CommandSender sender,
                                                @NotNull PlayerTargets.Target target) {
        DeportedPlayer record = this.service.get(target.uuid());
        if (record == null) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.CHECK_NOT_DEPORTED,
                    MessageContainer.value("player", target.name())));
            return sendHistory(sender, target.uuid());
        }

        Player online = Bukkit.getPlayer(target.uuid());
        Instant now = Instant.now();
        sender.sendMessage(this.messages.messageFor(MessageKeys.CHECK_DEPORTATION_STATUS,
                MessageContainer.value("player", target.name()),
                MessageContainer.value("reason", record.reason()),
                MessageContainer.markup("status", this.messages.messageFor(
                        online != null ? MessageKeys.STATUS_ONLINE : MessageKeys.STATUS_OFFLINE)),
                MessageContainer.markup("expires", expires(record, now)),
                MessageContainer.markup("remaining", this.messages.remaining(record.releaseAt(), now)),
                MessageContainer.markup("id", punishmentId(record))));
        return CompletableFuture.allOf(sendHistory(sender, target.uuid()),
                this.accounts.linkedTo(target.uuid(), address(online)).thenAccept(linked -> sendAlts(sender, linked)));
    }

    private @NotNull CompletableFuture<Void> sendHistory(@NotNull CommandSender sender, @NotNull UUID uuid) {
        return this.service.history(uuid, HISTORY_LIMIT).thenAccept(entries -> {
            if (entries.isEmpty()) {
                return;
            }
            sender.sendMessage(this.messages.messageFor(MessageKeys.HISTORY_HEADER));
            for (DeportationHistoryEntry entry : entries) {
                sender.sendMessage(this.messages.messageFor(MessageKeys.HISTORY_LINE,
                        MessageContainer.markup("event", eventLabel(entry.eventType())),
                        MessageContainer.markup("operator", operator(entry.operatorUuid())),
                        MessageContainer.value("when", UtcTimestamp.format(entry.occurredAt())),
                        MessageContainer.value("reason", entry.reason())));
            }
        });
    }

    private @NotNull Component eventLabel(@NotNull HistoryEventType type) {
        return this.messages.messageFor(switch (type) {
            case DEPORT -> MessageKeys.HISTORY_EVENT_DEPORT;
            case AMEND -> MessageKeys.HISTORY_EVENT_AMEND;
            case UNDEPORT -> MessageKeys.HISTORY_EVENT_UNDEPORT;
            case EXPIRE -> MessageKeys.HISTORY_EVENT_EXPIRE;
        });
    }

    /** Offline staff are shown by uuid: finding their name could block the main thread on a request to Mojang. */
    private @NotNull Component operator(@Nullable UUID operatorUuid) {
        if (operatorUuid == null) {
            return this.messages.messageFor(MessageKeys.HISTORY_OPERATOR_CONSOLE);
        }
        Player online = Bukkit.getPlayer(operatorUuid);
        return Component.text(online != null ? online.getName() : operatorUuid.toString());
    }

    private void sendAlts(@NotNull CommandSender sender, @NotNull Set<UUID> linked) {
        List<DeportedPlayer> alts = linked.stream()
                .map(this.service::get)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(CheckDeportCommand::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (alts.isEmpty()) {
            return;
        }
        sender.sendMessage(this.messages.messageFor(MessageKeys.ALTS_DEPORTED_HEADER));
        for (DeportedPlayer alt : alts) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.ALTS_DEPORTED_LINE,
                    MessageContainer.value("name", name(alt)),
                    MessageContainer.value("reason", alt.reason())));
        }
    }

    private static @NotNull String name(@NotNull DeportedPlayer record) {
        return Objects.requireNonNullElseGet(record.playerName(), () -> record.uuid().toString());
    }

    private static @Nullable InetAddress address(@Nullable Player online) {
        InetSocketAddress socket = online == null ? null : online.getAddress();
        return socket == null ? null : socket.getAddress();
    }

    private @NotNull Component expires(@NotNull DeportedPlayer record, @NotNull Instant now) {
        return record.releaseAt() == null || record.isExpired(now)
                ? this.messages.remaining(record.releaseAt(), now)
                : Component.text(UtcTimestamp.format(record.releaseAt()));
    }

    private @NotNull Component punishmentId(@NotNull DeportedPlayer record) {
        return record.libertyBansPunishmentId() == null
                ? this.messages.messageFor(MessageKeys.ID_UNAVAILABLE)
                : Component.text(record.libertyBansPunishmentId());
    }
}
