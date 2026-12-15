// What other plugins compile against: published as com.minecraftcitiesnetwork:deportation-api.
plugins {
    `java-library`
    id("deportation-conventions")
    id("deportation-publish")
}

dependencies {
    // The events are Bukkit events, so the API cannot avoid Paper's types. compileOnly, not compileOnlyApi: every
    // consumer brings its own Paper, and a published dependency would push this version onto them.
    compileOnly(libs.paper.api)
    testImplementation(libs.paper.api)
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            // Prefixed: a bare "api" would claim a generic coordinate in a shared repository.
            artifactId = "deportation-api"
            from(components["java"])
            pom {
                name.set("Deportation API")
                description.set("Public API for the Deportation plugin")
            }
        }
    }
}

tasks.javadoc {
    // Every public type and method is documented; a parameter named in its sentence needs no @param of its own.
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:all,-missing", "-quiet")
}
