plugins {
    id("com.gradleup.shadow")
}

// Every package the plugin shades is relocated here and nowhere else, so another plugin shipping a
// different version cannot clash. Add a package here when the plugin starts shading a new library.
val prefix = "com.minecraftcitiesnetwork.deportation.libraries"

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    listOf(
        "org.mariadb",
        "org.mybatis",
        "org.apache.ibatis",
        "org.incendo.cloud",
        "org.jetbrains.annotations",
        "org.intellij.lang",
        // No org.yaml: configurate-yaml 4.2.0 already shades snakeyaml under org.spongepowered.
        "org.spongepowered",
        "io.leangen.geantyref",
        // Arrives via configurate-core, and Paper ships its own copy. This package ONLY:
        // net.kyori.adventure must stay untouched so Paper's copy is used.
        "net.kyori.option",
    ).forEach {
        relocate(it, "$prefix.$it")
    }
}
