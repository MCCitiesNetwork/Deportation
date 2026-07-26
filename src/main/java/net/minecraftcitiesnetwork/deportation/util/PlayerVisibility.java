package net.minecraftcitiesnetwork.deportation.util;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.UUID;

/**
 * Applies and removes the per-viewer entity hiding that makes a deported player invisible.
 *
 * <h2>Why there are two directions</h2>
 * Bukkit's {@link Player#hidePlayer(Plugin, Player)} is a <em>pairwise</em> relationship: it hides
 * one player from one viewer. Nothing in Bukkit maintains it for players who connect later. Applying
 * it in only one direction is the bug this class exists to prevent:
 *
 * <ul>
 *   <li>{@link #hideFromAll} covers "this player just became deported" - every viewer online
 *       <em>at that moment</em> stops seeing them.</li>
 *   <li>{@link #hideDeportedFrom} covers "this viewer just connected" - the new arrival stops seeing
 *       everyone who is <em>already</em> deported.</li>
 * </ul>
 *
 * Before this class only the first existed, so every player who joined after a deportation saw the
 * deported player completely normally, and the invisibility silently degraded to nothing as the
 * player list turned over.
 *
 * <p>{@code hidePlayer}/{@code showPlayer} are tracked per plugin (Bukkit keeps a set of hiding
 * plugins per hidden player), so calling these repeatedly for the same pair is idempotent and does
 * not stack a reference count this plugin would have to unwind. Re-applying after a teleport or a
 * respawn is therefore safe and cheap.
 *
 * <p>All methods must be called on the main thread: {@code hidePlayer}, {@code showPlayer} and
 * {@link Bukkit#getOnlinePlayers()} are not thread-safe.
 */
public final class PlayerVisibility {

    private PlayerVisibility() {
        throw new AssertionError("Utility class");
    }

    /**
     * Hides {@code deported} from every other player currently online.
     *
     * <p>Call this when a deportation starts and again when a deported player joins, respawns or is
     * teleported - anything that can cause the server to resend their entity.
     *
     * @param plugin   the hiding plugin, so the hide can be undone by {@link #showToAll}
     * @param deported the player to hide
     */
    public static void hideFromAll(@NotNull Plugin plugin, @NotNull Player deported) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(deported)) {
                viewer.hidePlayer(plugin, deported);
            }
        }
    }

    /**
     * Shows {@code released} to every other player currently online, undoing {@link #hideFromAll}.
     *
     * <p>Call this on every undeport path - manual, expired, and expired-on-join - otherwise the
     * player stays invisible until they reconnect.
     *
     * @param plugin   the plugin that originally hid the player; must match the {@code plugin} passed
     *                 to {@link #hideFromAll}, or the hide is not lifted
     * @param released the player to reveal
     */
    public static void showToAll(@NotNull Plugin plugin, @NotNull Player released) {
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(released)) {
                viewer.showPlayer(plugin, released);
            }
        }
    }

    /**
     * Hides every currently-deported player from {@code viewer}.
     *
     * <p>This is the half that was missing. It must run for <em>every</em> join, not only the joins
     * of deported players, because the arriving player is the one whose view is wrong.
     *
     * <p>Iterates the deported set and resolves each uuid, rather than iterating the online list and
     * asking whether each player is deported: the deported set is typically a handful of entries and
     * mostly offline, while the online list is the full server. That makes the cost scale with the
     * number of deportations instead of with the player count, and the usual case - nobody deported -
     * costs nothing at all.
     *
     * <p>The deported set is supplied by the caller rather than by depending on the service, which
     * keeps this helper free of the service layer and trivially testable. The usual call is
     * {@code hideDeportedFrom(plugin, player, service.deportedUuids())}.
     *
     * @param plugin   the hiding plugin
     * @param viewer   the player whose view is being corrected
     * @param deported the uuids that are currently deported; offline ones are skipped
     */
    public static void hideDeportedFrom(@NotNull Plugin plugin, @NotNull Player viewer,
                                        @NotNull Collection<UUID> deported) {
        for (UUID uuid : deported) {
            Player other = Bukkit.getPlayer(uuid);
            if (other == null || other.equals(viewer)) {
                continue;
            }
            viewer.hidePlayer(plugin, other);
        }
    }
}
