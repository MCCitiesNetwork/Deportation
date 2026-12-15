package com.minecraftcitiesnetwork.deportation.config;

import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

/** The files in the jar, read the way {@link ConfigManager} reads them. */
public final class ShippedFiles {

    private ShippedFiles() {
    }

    static @NotNull InputStream open(@NotNull String name) {
        InputStream stream = ShippedFiles.class.getResourceAsStream('/' + name);
        Assertions.assertNotNull(stream, name + " is not on the test classpath");
        return stream;
    }

    static @NotNull String text(@NotNull String name) {
        try (InputStream stream = open(name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static @NotNull ConfigurationNode load(@NotNull String name) {
        return parse(text(name));
    }

    public static @NotNull ConfigurationNode parse(@NotNull String yaml) {
        try {
            return ConfigManager.loader(Logger.getAnonymousLogger()).buildAndLoadString(yaml);
        } catch (ConfigurateException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static @NotNull DeportationSettings settings(@NotNull String yaml) {
        try {
            DeportationSettings settings = parse(yaml).get(DeportationSettings.class);
            Assertions.assertNotNull(settings);
            return settings;
        } catch (ConfigurateException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
