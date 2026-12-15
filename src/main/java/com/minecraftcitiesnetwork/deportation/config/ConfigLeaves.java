package com.minecraftcitiesnetwork.deportation.config;

import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** The values of a configuration file, without the sections around them. */
public final class ConfigLeaves {

    private ConfigLeaves() {
    }

    /** @return every value by its dotted path, sorted. A list is one value. */
    public static @NotNull Map<String, ConfigurationNode> of(@NotNull ConfigurationNode root) {
        Map<String, ConfigurationNode> leaves = new TreeMap<>();
        collect(root, leaves);
        return leaves;
    }

    private static void collect(@NotNull ConfigurationNode node, @NotNull Map<String, ConfigurationNode> leaves) {
        if (node.isMap()) {
            node.childrenMap().values().forEach(child -> collect(child, leaves));
        } else if (!node.virtual() && node.key() != null) {
            leaves.put(Arrays.stream(node.path().array()).map(String::valueOf).collect(Collectors.joining(".")), node);
        }
    }
}
