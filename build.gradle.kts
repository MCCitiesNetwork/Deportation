plugins {
    id("deportation-conventions")
    id("com.gradleup.shadow")
    id("deportation-shared-relocation")
    alias(libs.plugins.run.paper)
}

dependencies {
    // Paper provides Adventure + MiniMessage transitively; never bundle them.
    compileOnly(libs.paper.api)

    // External plugin APIs - provided at runtime
    compileOnly(libs.libertybans.api)
    compileOnly(libs.luckperms.api)

    // The API other plugins compile against. Bundled, and never relocated: they look its classes up by name.
    implementation(project(":api"))

    // Command framework. Chosen over Brigadier because /deport takes flags.
    implementation(libs.cloud.paper)

    // Persistence. MyBatis supplies its own PooledDataSource, so there is no separate
    // connection pool: pool concurrency is bounded by ExecutorState's fixed DB pool.
    implementation(libs.mybatis)
    implementation(libs.mariadb.java.client)

    // Configuration
    implementation(libs.configurate.yaml)

    // Tests render messages and implement API interfaces, so they compile against these too.
    testImplementation(libs.paper.api)
    testImplementation(libs.libertybans.api)
    testImplementation(libs.luckperms.api)
    testImplementation(libs.testcontainers.mariadb)
}

tasks {
    build {
        dependsOn(shadowJar)
    }

    // The shaded jar takes the plain name. Without a classifier here the thin jar would write to
    // the same path, and whichever task ran last would win.
    jar {
        archiveClassifier.set("thin")
    }

    shadowJar {
        archiveClassifier.set("")
        // Relocations live in deportation-shared-relocation.
        mergeServiceFiles()
    }

    test {
        systemProperty("mariadb.image", "mariadb:${libs.versions.mariadb.server.get()}")
    }

    runServer {
        minecraftVersion(libs.versions.minecraft.get())
    }
}
