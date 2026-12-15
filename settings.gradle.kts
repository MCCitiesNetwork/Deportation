pluginManagement {
    repositories {
        gradlePluginPortal()
        // The MCCitiesNetwork plugwright fork, which can restart the server and run Minecraft 26.3.
        // Only that group is looked up here; every other plugin comes from the portal.
        maven {
            name = "mccities-snapshots"
            url = uri("https://maven.minecraftcitiesnetwork.com/snapshots")
            content {
                includeGroupByRegex("com\\.minecraftcitiesnetwork(\\..*)?")
            }
        }
    }
}

rootProject.name = "Deportation"

include("api", "e2e")
