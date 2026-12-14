package net.minecraftcitiesnetwork.deportation.visibility;

import net.minecraftcitiesnetwork.deportation.config.DeportationSettings;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.deport.DeportationService;
import net.minecraftcitiesnetwork.deportation.deport.UndeportCause;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** Puts a joining player's deportation into effect, and hides deported players from everyone who joins. */
public final class DeportedJoinListener implements Listener {

    private final Plugin plugin;
    private final Supplier<DeportationSettings> settings;
    private final DeportationService service;
    private final Logger logger;

    /** Guards the "join world is not loaded" warning so it is logged once, not once per join. */
    private final AtomicBoolean loggedMissingJoinWorld = new AtomicBoolean();

    public DeportedJoinListener(@NotNull Plugin plugin, @NotNull Supplier<DeportationSettings> settings,
                                @NotNull DeportationService service, @NotNull Logger logger) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.service = Objects.requireNonNull(service, "service");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Corrects what the joining player sees, whoever they are; hiding is pairwise, and nobody has hidden
     * the deported players from them yet. Then puts their own deportation into effect, or releases it if it
     * expired while they were away.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        PlayerVisibility.hideDeportedFrom(this.plugin, player, this.service::isDeported);

        DeportedPlayer record = this.service.get(uuid);
        if (record == null) {
            return;
        }

        if (record.isExpired(Instant.now())) {
            // The service logs every outcome.
            this.service.undeport(uuid, UndeportCause.EXPIRED);
            return;
        }

        PlayerVisibility.hideFromAll(this.plugin, player);
        teleportToJoinLocation(player);
    }

    /** Sends a deported player to {@code deport-join-location}, if there is one. They stay hidden. */
    private void teleportToJoinLocation(@NotNull Player player) {
        DeportationSettings.JoinLocation configured = this.settings.get().joinLocation();
        if (configured == null) {
            return;
        }
        Location destination = configured.toLocation();
        if (destination == null) {
            if (this.loggedMissingJoinWorld.compareAndSet(false, true)) {
                this.logger.warning("deport-join-location names the world '" + configured.world()
                        + "', which is not loaded. Join teleport skipped; this is logged once.");
            }
            return;
        }
        String name = player.getName();
        player.teleportAsync(destination, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(succeeded -> {
            if (!succeeded) {
                this.logger.warning("Join teleport failed for deported player " + name);
            }
        });
    }
}
