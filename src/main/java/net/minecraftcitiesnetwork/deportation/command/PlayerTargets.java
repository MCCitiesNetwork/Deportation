package net.minecraftcitiesnetwork.deportation.command;

import net.kyori.adventure.audience.Audience;
import net.minecraftcitiesnetwork.deportation.concurrent.Throwables;
import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import net.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.incendo.cloud.bukkit.parser.OfflinePlayerParser;
import org.incendo.cloud.component.CommandComponent;
import org.incendo.cloud.paper.util.sender.Source;
import org.incendo.cloud.parser.standard.StringParser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The player a command names.
 *
 * <p>The argument is plain text. Cloud's own player parser asks Mojang about a name the server has never seen,
 * on the main thread, and again for every key pressed while the rest of the command is typed.
 */
public final class PlayerTargets {

    private static final int MAX_NAME_LENGTH = 16;

    /** @param name as the server spells it, or as it was typed when the server does not know */
    public record Target(@NotNull UUID uuid, @NotNull String name) {
    }

    private final Function<String, @Nullable OfflinePlayer> known;
    private final Function<String, OfflinePlayer> lookup;
    private final Executor lookupExecutor;
    private final Executor mainThreadExecutor;
    private final MessageContainer messages;
    private final Logger logger;

    /**
     * @param known              answers at once, from memory, or gives {@code null}. Main thread
     * @param lookup             always answers, but may block on a request to Mojang
     * @param lookupExecutor     runs {@code lookup}, and reads player files
     * @param mainThreadExecutor runs everything after it
     */
    public PlayerTargets(@NotNull Function<String, @Nullable OfflinePlayer> known,
                         @NotNull Function<String, OfflinePlayer> lookup,
                         @NotNull Executor lookupExecutor, @NotNull Executor mainThreadExecutor,
                         @NotNull MessageContainer messages, @NotNull Logger logger) {
        this.known = Objects.requireNonNull(known, "known");
        this.lookup = Objects.requireNonNull(lookup, "lookup");
        this.lookupExecutor = Objects.requireNonNull(lookupExecutor, "lookupExecutor");
        this.mainThreadExecutor = Objects.requireNonNull(mainThreadExecutor, "mainThreadExecutor");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** The lookups of a running server. They stay off the database threads, which shutdown waits for. */
    public static @NotNull PlayerTargets of(@NotNull Plugin plugin, @NotNull Executor mainThreadExecutor,
                                            @NotNull MessageContainer messages) {
        Server server = plugin.getServer();
        return new PlayerTargets(name -> {
            Player online = server.getPlayerExact(name);
            return online != null ? online : server.getOfflinePlayerIfCached(name);
        }, server::getOfflinePlayer, task -> server.getScheduler().runTaskAsynchronously(plugin, task),
                mainThreadExecutor, messages, plugin.getLogger());
    }

    /** The command argument, suggesting the online players its user can see. */
    public static @NotNull CommandComponent.Builder<Source, String> argument() {
        return CommandComponent.<Source, String>builder("player", StringParser.stringParser())
                .suggestionProvider(new OfflinePlayerParser<>());
    }

    /**
     * Finds the player and runs the command on them, or says that nobody of that name has played here. Call it
     * on the main thread; {@code command} runs there too.
     *
     * @param name    as it was typed
     * @param label   the command, for the log
     * @param command the work, whose failure is logged and reported to the sender
     * @return completes when the command has finished, never exceptionally
     */
    public @NotNull CompletableFuture<Void> run(@NotNull Audience sender, @NotNull String name,
                                                @NotNull String label,
                                                @NotNull Function<Target, CompletableFuture<?>> command) {
        return find(name).<Void>thenCompose(target -> {
            if (target == null) {
                sender.sendMessage(this.messages.messageFor(MessageKeys.PLAYER_NOT_FOUND,
                        MessageContainer.value("player", name)));
                return CompletableFuture.completedFuture(null);
            }
            return command.apply(target).thenApply(ignored -> null);
        }).exceptionally(ex -> {
            this.logger.log(Level.SEVERE, label + " failed for " + name, Throwables.unwrap(ex));
            CommandFailures.send(sender, this.messages);
            return null;
        });
    }

    private @NotNull CompletableFuture<@Nullable Target> find(@NotNull String name) {
        if (name.length() > MAX_NAME_LENGTH) {
            return CompletableFuture.completedFuture(null);
        }
        OfflinePlayer player = this.known.apply(name);
        if (player != null && player.isOnline()) {
            return CompletableFuture.completedFuture(target(player, name));
        }
        // An unknown name still resolves to somebody, and only their file tells whether they ever played. It only
        // exists once they first left, so somebody who joined meanwhile counts as well.
        return CompletableFuture.supplyAsync(() -> {
            OfflinePlayer found = player != null ? player : this.lookup.apply(name);
            return new Found(found, found.hasPlayedBefore());
        }, this.lookupExecutor).thenApplyAsync(found -> found.playedBefore() || found.player().isOnline()
                ? target(found.player(), name) : null, this.mainThreadExecutor);
    }

    private record Found(@NotNull OfflinePlayer player, boolean playedBefore) {
    }

    private static @NotNull Target target(@NotNull OfflinePlayer player, @NotNull String typed) {
        return new Target(player.getUniqueId(), Objects.requireNonNullElse(player.getName(), typed));
    }
}
