package com.minecraftcitiesnetwork.deportation.config;

import net.kyori.adventure.audience.Audience;
import com.minecraftcitiesnetwork.deportation.concurrent.Async;
import com.minecraftcitiesnetwork.deportation.concurrent.Throwables;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

/** {@code /deportation reload}: re-reads config.yml and language.yml, or changes nothing at all. */
public final class ReloadCommand {

    private static final String PERMISSION = "deportation.reload";

    private final ConfigManager config;
    private final Executor ioExecutor;
    private final Executor mainThreadExecutor;
    private final Logger logger;

    public ReloadCommand(@NotNull ConfigManager config, @NotNull Executor ioExecutor,
                         @NotNull Executor mainThreadExecutor, @NotNull Logger logger) {
        this.config = Objects.requireNonNull(config, "config");
        this.ioExecutor = Objects.requireNonNull(ioExecutor, "ioExecutor");
        this.mainThreadExecutor = Objects.requireNonNull(mainThreadExecutor, "mainThreadExecutor");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    public void register(@NotNull CommandManager<Source> manager) {
        manager.command(manager.commandBuilder("deportation")
                .literal("reload")
                .permission(PERMISSION)
                .handler(context -> reload(context.sender().source())));
    }

    @NotNull CompletableFuture<Void> reload(@NotNull Audience sender) {
        return Async
                .call(() -> {
                    this.config.reload();
                    return null;
                }, this.ioExecutor)
                .thenRunAsync(() -> reply(sender, MessageKeys.RELOAD_SUCCESS), this.mainThreadExecutor)
                .exceptionally(ex -> {
                    this.logger.log(Level.SEVERE, "Could not reload the configuration.", Throwables.unwrap(ex));
                    reply(sender, MessageKeys.RELOAD_FAILED);
                    return null;
                });
    }

    private void reply(@NotNull Audience sender, @NotNull String messageKey) {
        sender.sendMessage(this.config.messages().messageFor(messageKey));
    }
}
