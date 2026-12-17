package com.minecraftcitiesnetwork.deportation.restriction;

import com.minecraftcitiesnetwork.deportation.config.DeportationSettings;
import com.minecraftcitiesnetwork.deportation.localisation.MessageKeys;
import com.minecraftcitiesnetwork.deportation.localisation.TestMessages;
import net.kyori.adventure.text.Component;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The decisions that differ per event. Whether each event fires at all is for the live tests. */
class RestrictionListenerTest {

    private final UUID uuid = UUID.randomUUID();
    private final List<Component> received = new ArrayList<>();
    private final Player player = (Player) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{Player.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> this.uuid;
                case "sendMessage" -> {
                    this.received.add((Component) args[0]);
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method.getName());
            });

    private @NotNull RestrictionListener listener(boolean deported) {
        return new RestrictionListener(DeportationSettings::defaults, TestMessages.shipped(),
                id -> deported && id.equals(this.uuid), new DenialCooldown(System::nanoTime));
    }

    private @NotNull PlayerInteractEvent click(@NotNull Action action, @NotNull EquipmentSlot hand) {
        return new PlayerInteractEvent(this.player, action, null, null, BlockFace.SELF, hand);
    }

    @Test
    void theOffHandIsRestrictedLikeTheMainHand() {
        PlayerInteractEvent event = click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND);

        listener(true).onPlayerInteract(event);

        Assertions.assertEquals(Event.Result.DENY, event.useItemInHand());
    }

    @Test
    void oneClickWithBothHandsExplainsItselfOnce() {
        RestrictionListener listener = listener(true);

        listener.onPlayerInteract(click(Action.RIGHT_CLICK_AIR, EquipmentSlot.HAND));
        listener.onPlayerInteract(click(Action.RIGHT_CLICK_AIR, EquipmentSlot.OFF_HAND));

        Assertions.assertEquals(List.of(TestMessages.shipped().messageFor(MessageKeys.CANNOT_INTERACT)),
                this.received);
    }

    @Test
    void steppingOnAPlateIsRestrictedSilently() {
        PlayerInteractEvent event = new PlayerInteractEvent(this.player, Action.PHYSICAL, null, null,
                BlockFace.SELF, null);

        listener(true).onPlayerInteract(event);

        Assertions.assertEquals(Event.Result.DENY, event.useItemInHand());
        Assertions.assertEquals(List.of(), this.received);
    }

    @Test
    void anOffHandClickOnAnEntityIsRestricted() {
        PlayerInteractAtEntityEvent event = new PlayerInteractAtEntityEvent(this.player, this.player,
                new Vector(), EquipmentSlot.OFF_HAND);

        listener(true).onPlayerInteractEntity(event);

        Assertions.assertTrue(event.isCancelled());
    }

    @Test
    void somebodyWhoIsNotDeportedIsLeftAlone() {
        PlayerInteractEvent event = click(Action.RIGHT_CLICK_AIR, EquipmentSlot.HAND);

        listener(false).onPlayerInteract(event);

        Assertions.assertNotEquals(Event.Result.DENY, event.useItemInHand());
        Assertions.assertEquals(List.of(), this.received);
    }

    /** Plugins such as MyCommand run their block commands at NORMAL unless the event is already cancelled. */
    @Test
    void interactionIsCancelledBeforePluginsAtNormalPriorityActOnIt() throws NoSuchMethodException {
        org.bukkit.event.EventHandler handler = RestrictionListener.class
                .getMethod("onPlayerInteract", PlayerInteractEvent.class)
                .getAnnotation(org.bukkit.event.EventHandler.class);

        Assertions.assertEquals(org.bukkit.event.EventPriority.LOWEST, handler.priority());
    }
}
