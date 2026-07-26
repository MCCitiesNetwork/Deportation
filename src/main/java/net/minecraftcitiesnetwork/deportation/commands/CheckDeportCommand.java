package net.minecraftcitiesnetwork.deportation.commands;

import net.kyori.adventure.text.Component;
import net.minecraftcitiesnetwork.deportation.data.DeportationHistoryEntry;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.data.HistoryEventType;
import net.minecraftcitiesnetwork.deportation.libertybans.LibertyBansIntegration;
import net.minecraftcitiesnetwork.deportation.libertybans.LibertyBansIntegration.LinkedDeportedAccount;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.incendo.cloud.bukkit.parser.OfflinePlayerParser;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.paper.PaperCommandManager;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@code /checkdeport <player>} (aliases {@code /deportcheck}, {@code /deportstatus}).
 *
 * <p>Reports the deportation record from the service cache, then lists any linked alt accounts that
 * are themselves deported.
 *
 * <h2>Every formatted slot is a Component, never a string of tags</h2>
 * The {@code expires}, {@code remaining}, {@code status} and {@code id} slots are {@link Component}s
 * injected with {@link MessageContainer#markup}; the stored, staff-typed reason goes in with
 * {@link MessageContainer#value}. Building a slot by concatenating MiniMessage tags into a string
 * and substituting it with {@code Placeholder.parsed} would re-parse the whole template, reason
 * included, as markup. This class does not import {@code Placeholder}.
 *
 * <h2>Alts</h2>
 * The subject's address is resolved on the main thread before the lookup — never inside the async
 * callback, where Bukkit access is unsafe — and the service's own cache answers "is this alt
 * deported?".
 *
 * <h2>History</h2>
 * The most recent {@link #HISTORY_LIMIT} events are listed, for a currently-deported player
 * <em>and</em> for one who is not: history is never pruned, so "this player has been deported four
 * times before" is exactly the question a staff member is asking when they run this command. The
 * read is asynchronous and cannot fail the command — {@link DeportationService#history} logs a
 * failure and yields an empty list, in which case no history section is printed.
 *
 * <p>Operator names are resolved with {@code Bukkit.getPlayer(uuid)} only, falling back to the raw
 * UUID. {@code Bukkit.getOfflinePlayer(uuid).getName()} would be prettier for offline staff and can
 * block the main thread on a Mojang profile lookup, which is not a trade this command gets to make.
 */
public final class CheckDeportCommand {

    private static final String PERMISSION = "deportation.check";

    /**
     * How many history entries to show. Small on purpose: this is a chat-window summary, not a log
     * viewer, and the table is never pruned so an unbounded list would scroll a busy player's whole
     * record past the staff member.
     */
    private static final int HISTORY_LIMIT = 5;

    /**
     * Expiry timestamps are rendered in UTC with an explicit locale, matching how LibertyBans
     * records deportation expiries in punishment reasons. A single reused immutable formatter, not
     * {@code SimpleDateFormat}: that is not thread-safe and silently adopts the server's default
     * zone and locale, so two staff members could read the same expiry differently.
     */
    private static final DateTimeFormatter EXPIRY_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
                    .withZone(ZoneOffset.UTC);

    private final PaperCommandManager.Bootstrapped<Source> commandManager;
    private final DeportationService service;
    private final LibertyBansIntegration libertyBans;
    private final MessageContainer messages;
    private final Logger logger;

    public CheckDeportCommand(@NotNull PaperCommandManager.Bootstrapped<Source> commandManager,
                              @NotNull DeportationService service,
                              @NotNull LibertyBansIntegration libertyBans,
                              @NotNull MessageContainer messages,
                              @NotNull Logger logger) {
        this.commandManager = Objects.requireNonNull(commandManager, "commandManager");
        this.service = Objects.requireNonNull(service, "service");
        this.libertyBans = Objects.requireNonNull(libertyBans, "libertyBans");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.logger = Objects.requireNonNull(logger, "logger");
        registerCommand();
    }

    private void registerCommand() {
        this.commandManager.command(
                this.commandManager.commandBuilder("checkdeport", "deportcheck", "deportstatus")
                        .permission(PERMISSION)
                        .required("player", OfflinePlayerParser.offlinePlayerParser())
                        .handler(this::handleCheckDeport)
        );
    }

    private void handleCheckDeport(@NotNull CommandContext<Source> context) {
        CommandSender sender = context.sender().source();
        OfflinePlayer target = context.get("player");
        UUID uuid = target.getUniqueId();
        String displayName = CommandTargets.displayName(target);

        if (CommandTargets.neverPlayed(target)) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.PLAYER_NOT_FOUND,
                    MessageContainer.value("player", displayName)));
            return;
        }

        DeportedPlayer record = this.service.get(uuid);
        if (record == null) {
            sender.sendMessage(this.messages.messageFor(MessageKeys.CHECK_NOT_DEPORTED,
                    MessageContainer.value("player", displayName)));
            // Not deported now does not mean never deported, and that is worth knowing.
            reportHistory(sender, uuid);
            return;
        }

        Instant now = Instant.now();
        boolean online = target.isOnline();
        sender.sendMessage(this.messages.messageFor(MessageKeys.CHECK_DEPORTATION_STATUS,
                MessageContainer.value("player", record.playerName()),
                // The reason is untrusted staff-typed text: literal, never markup.
                MessageContainer.value("reason", record.reason()),
                MessageContainer.markup("status", this.messages.messageFor(
                        online ? MessageKeys.STATUS_ONLINE : MessageKeys.STATUS_OFFLINE)),
                MessageContainer.markup("expires", expiresComponent(record, now)),
                MessageContainer.markup("remaining", DeportationService.remainingComponent(
                        this.messages, record.releaseAt(), now)),
                MessageContainer.markup("id", punishmentIdComponent(record))));

        reportHistory(sender, uuid);
        reportDeportedAlts(sender, target, uuid);
    }

    /**
     * Lists the most recent audit entries for this player, newest first.
     *
     * <p>{@link DeportationService#history} completes on the main thread and never exceptionally, so
     * there is no thread hop and no failure branch to write here: a failed read arrives as an empty
     * list (already logged at {@code SEVERE} by the service) and prints nothing, exactly as a player
     * with no history does. The header is only sent once an entry has been found, so this section is
     * invisible rather than empty.
     */
    private void reportHistory(@NotNull CommandSender sender, @NotNull UUID uuid) {
        this.service.history(uuid, HISTORY_LIMIT).thenAccept(entries -> {
            if (entries.isEmpty()) {
                return;
            }
            sender.sendMessage(this.messages.messageFor(MessageKeys.HISTORY_HEADER));
            for (DeportationHistoryEntry entry : entries) {
                sender.sendMessage(this.messages.messageFor(MessageKeys.HISTORY_LINE,
                        MessageContainer.value("event", eventLabel(entry.eventType())),
                        MessageContainer.markup("operator", operatorComponent(entry.operatorUuid())),
                        MessageContainer.value("when", EXPIRY_FORMAT.format(entry.occurredAt())),
                        // Stored, staff-typed text: literal, never markup.
                        MessageContainer.value("reason", entry.reason())));
            }
        });
    }

    /**
     * @return {@code DEPORT} rendered as {@code Deport}. Deliberately derived from the enum rather
     *         than given four {@code language.yml} keys of its own: the constant names are part of
     *         the on-disk format and are not going to change, and four more keys would be four more
     *         chances for the {@code MessageKeys} sync test to be the only thing that notices.
     */
    private static @NotNull String eventLabel(@NotNull HistoryEventType type) {
        String name = type.name();
        return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
    }

    /**
     * @param operatorUuid the acting staff member, or {@code null} for the console and for an
     *                     automatic expiry
     * @return the operator's name if they are online, otherwise their UUID, or the
     *         {@code history-operator-console} fragment. Never resolved through
     *         {@code OfflinePlayer#getName()}, which can block the main thread on a profile lookup.
     */
    private @NotNull Component operatorComponent(@Nullable UUID operatorUuid) {
        if (operatorUuid == null) {
            return this.messages.messageFor(MessageKeys.HISTORY_OPERATOR_CONSOLE);
        }
        Player online = Bukkit.getPlayer(operatorUuid);
        return Component.text(online != null ? online.getName() : operatorUuid.toString());
    }

    /**
     * Lists linked accounts that are also deported.
     *
     * <p>The address is resolved here, on the main thread, and handed to the integration; the
     * integration is documented as needing that because {@code Player#getAddress()} must not be
     * touched from its callback threads. Passing {@code null} lets LibertyBans fall back to the most
     * recent address it recorded for the subject, which is what makes this work for an offline
     * player.
     */
    private void reportDeportedAlts(@NotNull CommandSender sender,
                                    @NotNull OfflinePlayer target,
                                    @NotNull UUID uuid) {
        InetAddress address = currentAddress(target);
        this.libertyBans.findDeportedLinkedAlts(uuid, address, this.service::get)
                .thenAccept(alts -> sendAlts(sender, uuid, alts))
                // The status line has already been sent; a failed alts lookup must not be silent,
                // but it also must not look like the whole command failed - so this logs only.
                .exceptionally(ex -> CommandTargets.logFailure(this.logger, ex,
                        "Could not list deported alts for " + uuid));
    }

    private void sendAlts(@NotNull CommandSender sender,
                          @NotNull UUID subject,
                          @NotNull List<LinkedDeportedAccount> alts) {
        boolean headerSent = false;
        for (LinkedDeportedAccount alt : alts) {
            if (alt.uuid().equals(subject)) {
                continue;
            }
            if (!headerSent) {
                sender.sendMessage(this.messages.messageFor(MessageKeys.ALTS_DEPORTED_HEADER));
                headerSent = true;
            }
            sender.sendMessage(this.messages.messageFor(MessageKeys.ALTS_DEPORTED_LINE,
                    MessageContainer.value("name", alt.displayName()),
                    MessageContainer.value("reason", alt.deportReason())));
        }
    }

    /** Main thread only. @return the subject's current address, or {@code null} when offline. */
    private static @Nullable InetAddress currentAddress(@NotNull OfflinePlayer target) {
        Player online = target.getPlayer();
        if (online == null) {
            return null;
        }
        InetSocketAddress socketAddress = online.getAddress();
        return socketAddress == null ? null : socketAddress.getAddress();
    }

    /** @return the expiry date, or the shared "permanent"/"expired" fragment */
    private @NotNull Component expiresComponent(@NotNull DeportedPlayer record,
                                                @NotNull Instant now) {
        Instant releaseAt = record.releaseAt();
        if (releaseAt == null) {
            return this.messages.messageFor(MessageKeys.TIME_PERMANENT);
        }
        if (record.isExpired(now)) {
            return this.messages.messageFor(MessageKeys.TIME_EXPIRED);
        }
        return Component.text(EXPIRY_FORMAT.format(releaseAt));
    }

    /** @return the LibertyBans punishment ID, or the configured "not available" fragment */
    private @NotNull Component punishmentIdComponent(@NotNull DeportedPlayer record) {
        Long punishmentId = record.libertyBansPunishmentId();
        return punishmentId == null
                ? this.messages.messageFor(MessageKeys.ID_UNAVAILABLE)
                : Component.text(Long.toString(punishmentId));
    }
}
