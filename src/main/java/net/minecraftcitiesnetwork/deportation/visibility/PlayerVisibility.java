package net.minecraftcitiesnetwork.deportation.visibility;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;
import java.util.function.Predicate;

/**
 * The hiding that makes a deported player invisible.
 *
 * <p>Bukkit hides one player from one viewer and forgets about anybody who connects later. So there are two
 * directions: a player who becomes deported is hidden from everyone online, and a viewer who connects has
 * everyone already deported hidden from them.
 *
 * <p>Hiding twice is harmless. Main thread only.
 */
public final class PlayerVisibility {

    private PlayerVisibility() {
    }

    /** Hides {@code deported} from everyone online. It lasts until they leave, through teleports and worlds. */
    public static void hideFromAll(@NotNull Plugin plugin, @NotNull Player deported) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(deported)) {
                viewer.hidePlayer(plugin, deported);
            }
        }
    }

    /** Undoes {@link #hideFromAll}. {@code plugin} must be the one that hid them. */
    public static void showToAll(@NotNull Plugin plugin, @NotNull Player released) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(released)) {
                viewer.showPlayer(plugin, released);
            }
        }
    }

    /** Hides everyone online who is {@code deported} from {@code viewer}. */
    public static void hideDeportedFrom(@NotNull Plugin plugin, @NotNull Player viewer,
                                        @NotNull Predicate<UUID> deported) {
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.equals(viewer) && deported.test(other.getUniqueId())) {
                viewer.hidePlayer(plugin, other);
            }
        }
    }
}
