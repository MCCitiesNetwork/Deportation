package com.minecraftcitiesnetwork.deportation.restriction;

import io.papermc.paper.event.player.AsyncChatEvent;
import com.minecraftcitiesnetwork.deportation.config.DeportationSettings;
import com.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Enforces the restrictions that apply to a deported player, each behind its own switch in {@code config.yml}.
 *
 * <p>The player is told why at most once per {@link DenialCooldown#PERIOD} and message, because several of these
 * events fire many times a second.
 *
 * <p>{@link #onPlayerChat} runs off the main thread, so everything it touches is thread-safe.
 */
public final class RestrictionListener implements Listener {

    private final Supplier<DeportationSettings> settings;
    private final MessageContainer messages;
    private final Predicate<UUID> deported;
    private final DenialCooldown cooldown;

    /**
     * @param settings read at the point of use, so a reload takes effect immediately
     * @param deported whether a player is currently deported; called off the main thread for chat
     */
    public RestrictionListener(@NotNull Supplier<DeportationSettings> settings, @NotNull MessageContainer messages,
                               @NotNull Predicate<UUID> deported, @NotNull DenialCooldown cooldown) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.deported = Objects.requireNonNull(deported, "deported");
        this.cooldown = Objects.requireNonNull(cooldown, "cooldown");
    }

    /** Drops this player's denial cooldowns, the only per-session state this listener owns. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        this.cooldown.forget(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerChat(@NotNull AsyncChatEvent event) {
        restrict(event, event.getPlayer(), Restriction.CHAT);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignChange(@NotNull SignChangeEvent event) {
        restrict(event, event.getPlayer(), Restriction.SIGN_EDITING);
    }

    /** Both writing and signing a book. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerEditBook(@NotNull PlayerEditBookEvent event) {
        restrict(event, event.getPlayer(), Restriction.BOOK_EDITING);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerCommand(@NotNull PlayerCommandPreprocessEvent event) {
        // Almost nobody is deported, so ask that before comparing the line with the list.
        if (this.deported.test(event.getPlayer().getUniqueId())
                && !AllowedCommands.allows(this.settings.get().allowedCommands(), event.getMessage())) {
            restrict(event, event.getPlayer(), Restriction.COMMANDS);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(@NotNull BlockBreakEvent event) {
        restrict(event, event.getPlayer(), Restriction.BLOCK_BREAK);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(@NotNull BlockPlaceEvent event) {
        restrict(event, event.getPlayer(), Restriction.BLOCK_PLACE);
    }

    /**
     * Both hands are restricted: with nothing usable in the main hand, only the off-hand pass acts, so skipping it
     * lets an ender pearl or a lever through.
     *
     * <p>Unlike the others, this one also sees cancelled events. The server fires it cancelled in ordinary
     * situations, such as a click on air, where the item in the hand is still used unless that is denied too.
     *
     * <p>A pressure plate or tripwire is blocked without a message, since nobody steps on one deliberately.
     *
     * <p>This runs first, at LOWEST, because plugins that act on a click (MyCommand's block sets, for one) do so at
     * NORMAL and skip only an event that is already cancelled.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerInteract(@NotNull PlayerInteractEvent event) {
        if (event.getAction() == Action.PHYSICAL) {
            block(event, event.getPlayer(), Restriction.INTERACT);
        } else {
            restrict(event, event.getPlayer(), Restriction.INTERACT);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteractEntity(@NotNull PlayerInteractEntityEvent event) {
        restrict(event, event.getPlayer(), Restriction.INTERACT);
    }

    /** Armour stands act on this one. It has a handler list of its own on 1.21.8, and its parent's on 26.3. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteractAtEntity(@NotNull PlayerInteractAtEntityEvent event) {
        onPlayerInteractEntity(event);
    }

    /** Taking or swapping an armour stand's equipment; also a separate handler list. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArmorStandManipulate(@NotNull PlayerArmorStandManipulateEvent event) {
        onPlayerInteractEntity(event);
    }

    /** Breaking a painting or item frame is not entity damage. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHangingBreak(@NotNull HangingBreakByEntityEvent event) {
        restrict(event, event.getRemover(), Restriction.INTERACT);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamageByEntity(@NotNull EntityDamageByEntityEvent event) {
        restrict(event, event.getDamager(), Restriction.INTERACT);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleEnter(@NotNull VehicleEnterEvent event) {
        restrict(event, event.getEntered(), Restriction.INTERACT);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleDamage(@NotNull VehicleDamageEvent event) {
        restrict(event, event.getAttacker(), Restriction.INTERACT);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryOpen(@NotNull InventoryOpenEvent event) {
        restrict(event, event.getPlayer(), Restriction.INVENTORY);
    }

    /** The player's own inventory opens without an event. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryClick(@NotNull InventoryClickEvent event) {
        restrict(event, event.getWhoClicked(), Restriction.INVENTORY);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerPickupItem(@NotNull EntityPickupItemEvent event) {
        restrict(event, event.getEntity(), Restriction.ITEM_PICKUP);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDropItem(@NotNull PlayerDropItemEvent event) {
        restrict(event, event.getPlayer(), Restriction.ITEM_DROP);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(@NotNull EntityDamageEvent event) {
        restrict(event, event.getEntity(), Restriction.DAMAGE_IMMUNITY);
    }

    /** Cancels what a deported player did, and tells them why if the restriction has a message for it. */
    private void restrict(@NotNull Cancellable event, @Nullable Entity who, @NotNull Restriction restriction) {
        String message = restriction.denialMessageKey();
        if (block(event, who, restriction) && message != null
                && this.cooldown.tryAcquire(who.getUniqueId(), message)) {
            who.sendMessage(this.messages.messageFor(message));
        }
    }

    /** @return whether {@code who} is a deported player, and the event is now cancelled for that reason */
    private boolean block(@NotNull Cancellable event, @Nullable Entity who, @NotNull Restriction restriction) {
        if (!(who instanceof Player) || !this.settings.get().restrictions().has(restriction)
                || !this.deported.test(who.getUniqueId())) {
            return false;
        }
        event.setCancelled(true);
        return true;
    }
}
