package com.minecraftcitiesnetwork.deportation.e2e;

import com.minecraftcitiesnetwork.deportation.restriction.RestrictionListener;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/**
 * An event subclass with its own handler list does not reach a handler for its parent, so each one needs a handler of
 * its own. This looks for those that {@link RestrictionListener} misses, in whichever Paper API it runs on.
 */
final class HandlerCoverage {

    private HandlerCoverage() {
    }

    /** @return the subclasses of restricted events that a deported player could use unrestricted */
    static @NotNull Set<Class<?>> missed() throws IOException, URISyntaxException {
        Set<Class<?>> handled = Arrays.stream(RestrictionListener.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(EventHandler.class))
                .map(method -> method.getParameterTypes()[0])
                .collect(Collectors.toSet());

        Set<Class<?>> separate = paperEvents().stream()
                .filter(event -> handled.stream().anyMatch(parent -> parent != event && parent.isAssignableFrom(event)))
                .filter(HandlerCoverage::hasOwnHandlerList)
                .collect(Collectors.toSet());

        // The one subclass that has a list of its own in every supported version.
        if (!separate.contains(PlayerArmorStandManipulateEvent.class)) {
            throw new IllegalStateException("The search is broken: it found only " + separate);
        }
        separate.removeAll(handled);
        return separate;
    }

    private static boolean hasOwnHandlerList(@NotNull Class<?> event) {
        return Arrays.stream(event.getDeclaredMethods()).anyMatch(method ->
                method.getReturnType() == HandlerList.class && method.getParameterCount() == 0);
    }

    private static @NotNull List<Class<?>> paperEvents() throws IOException, URISyntaxException {
        File api = new File(Event.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (JarFile jar = new JarFile(api)) {
            return jar.stream().map(entry -> entry.getName())
                    .filter(name -> name.endsWith("Event.class"))
                    .<Class<?>>map(name -> load(name.substring(0, name.length() - ".class".length()).replace('/', '.')))
                    .filter(Event.class::isAssignableFrom)
                    .toList();
        }
    }

    private static @NotNull Class<?> load(@NotNull String name) {
        try {
            return Class.forName(name, false, Event.class.getClassLoader());
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
