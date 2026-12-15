import me.drownek.plugwright.local.LocalMode

/*
 * Live-server tests: real Paper servers with Deportation, LibertyBans, LuckPerms and MariaDB, driven
 * by bots. This project's jar is a test-only companion plugin (see ProbePlugin); src/test/e2e holds
 * the specs. Needs Docker and Node.js. Never wired into test, check or build.
 *
 *     ./gradlew :e2e:plugwrightTest -PacceptMinecraftEula=true              every spec, both servers at once
 *     ./gradlew :e2e:plugwrightTestMc263 -PacceptMinecraftEula=true         one server
 *     ... -PtestFiles=restrictions  -PtestNames=armour                      some of the specs
 */
plugins {
    id("deportation-conventions")
    alias(libs.plugins.plugwright)
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly(libs.libertybans.api)
    compileOnly(libs.luckperms.api)
    compileOnly(project(":"))
    compileOnly(project(":api"))

    testImplementation(project(":"))
    testRuntimeOnly(libs.paper.api)
}

tasks.test {
    // LiveTestCoverageTest reads the specs, so a changed spec has to re-run it.
    inputs.files("src/test/e2e/tests", "src/test/e2e/support")
        .withPropertyName("liveSpecs")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// Plugwright starts each server on this project's toolchain, and Paper 26.3 needs Java 25. Everything else here
// keeps to the plugin's own JDK, so an ordinary build needs no other.
java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
val pluginJava = JavaLanguageVersion.of(libs.versions.java.get())
tasks.withType<JavaCompile>().configureEach {
    javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(pluginJava) })
}
tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(pluginJava) })
}
tasks.withType<Checkstyle>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(pluginJava) })
}

tasks.jar {
    archiveFileName.set("DeportationE2eProbe.jar")
}

/** One server under test. Its ports avoid those of the other MCCitiesNetwork live suites. */
class ServerUnderTest(
    val name: String, val minecraft: String, val port: Int,
    val paperBuild: Int, val paperSha256: String,
    val libertyBansUrl: String, val libertyBansSha512: String,
) {
    /** How Plugwright ends the names of this server's tasks. */
    val suffix = name.replaceFirstChar(Char::uppercase)

    val paperUrl = "https://fill-data.papermc.io/v1/objects/$paperSha256/paper-$minecraft-$paperBuild.jar"
}

val servers = listOf(
    // The version the plugin compiles against.
    ServerUnderTest(
        "mc1218", "1.21.8", 26065,
        60,
        "8de7c52c3b02403503d16fac58003f1efef7dd7a0256786843927fa92ee57f1e",
        "https://cdn.modrinth.com/data/PgXAUxLZ/versions/7WLjonzv/LibertyBans_Release-1.1.4.jar",
        "1943587f73a8ad6e3f1f8ef4bab037437f381e8ccd5811474dda4ea03c029b307c367061954b2751d9c945d6742731eaeb44f1e0ad4c3f2b740319c78ccc50ec",
    ),
    // The newest version, which the other MCCitiesNetwork plugins target.
    ServerUnderTest(
        "mc263", "26.3", 26165,
        277,
        "7b1ede07ecd07adea3b6fa1f6438a4e05c9ad7884306f9f91529e702be66c425",
        "https://cdn.modrinth.com/data/PgXAUxLZ/versions/TUuNKL02/LibertyBans_Release-1.2.0-M1.jar",
        "caba7a0a108bd802bb92bd5f3865de69e4856c57fa8bb86150467b77b578fff689ac120e019fb4379d6c16e5b01d42306cbc1a3e8673de592542495b534037f3",
    ),
)

// Plugwright accepts the Minecraft EULA by default. Only the person running the tests may, so the
// value always comes from their -PacceptMinecraftEula, and no server starts without it.
val acceptMinecraftEula = providers.gradleProperty("acceptMinecraftEula").map(String::toBoolean).orElse(false)

val downloads = layout.buildDirectory.dir("e2e")

val downloadLuckPerms by tasks.registering(VerifiedDownload::class) {
    url.set("https://cdn.modrinth.com/data/Vebnzrzj/versions/b0mk8uS6/LuckPerms-Bukkit-5.5.71.jar")
    checksum.set("SHA-512:188a91f0a543d23bfda32385fca6db63d61e49c8a422bd452a260bd9cbc6a7d7" +
        "fe45071199e9fca8f3ce43c2b41ee84fd315bd15464577028ff3951a7d4fab27")
    target.set(downloads.map { it.file("LuckPerms.jar") })
}

evaluationDependsOn(":")
val deportationJar = rootProject.tasks.named<AbstractArchiveTask>("shadowJar")
// -PdeportationJar=<path> runs the specs against another build, to see which fail on it.
val deportationJarOverride = providers.gradleProperty("deportationJar").map { file(it) }

/** Of the test database, on localhost. */
val databasePort = 3327

val composeFile = layout.projectDirectory.file("compose.e2e.yml").asFile.absolutePath

// Compose reads the file for `down` as well, so both tasks need these.
tasks.withType<Exec>().configureEach {
    environment("MARIADB_VERSION", libs.versions.mariadb.server.get())
    environment("MARIADB_PORT", databasePort)
}

val startE2eDb by tasks.registering(Exec::class) {
    description = "Starts the throwaway MariaDB the live-server tests use."
    // --wait blocks until the healthcheck passes, so the server never races the database.
    commandLine("docker", "compose", "-f", composeFile, "up", "-d", "--wait")
}

val stopE2eDb by tasks.registering(Exec::class) {
    description = "Stops the live-server tests' MariaDB and deletes its data."
    commandLine("docker", "compose", "-f", composeFile, "down", "-v")
    mustRunAfter(tasks.matching(::runsSpecs))
}

plugwright {
    testsDir.set(file("src/test/e2e"))
    primaryEnvironment.set(servers.first().name)
    // plugwrightTest runs both servers at once. They share nothing: each has its own ports, files and schema.
    matrix {
        parallel.set(true)
        maxParallel.set(servers.size)
    }
}

servers.forEach { server ->
    val suffix = server.suffix
    val paper = tasks.register<VerifiedDownload>("downloadPaper$suffix") {
        url.set(server.paperUrl)
        checksum.set("SHA-256:" + server.paperSha256)
        target.set(downloads.map { it.file("paper-${server.minecraft}.jar") })
    }
    val libertyBans = tasks.register<VerifiedDownload>("downloadLibertyBans$suffix") {
        url.set(server.libertyBansUrl)
        checksum.set("SHA-512:" + server.libertyBansSha512)
        target.set(downloads.map { it.file("LibertyBans-${server.name}.jar") })
    }

    plugwright.environments.create(server.name, LocalMode) {
        minecraftVersion.set(server.minecraft)
        acceptEula.set(acceptMinecraftEula)
        port.set(server.port)
        rconPort.set(server.port + 10)
        useExternalPluginsOnly.set(true)
        plugins { local("new-players") }
        writeFiles {
            // Plugwright keeps a server.jar whose marker names the requested version, so it runs the
            // pinned build rather than downloading the newest.
            file("server.jar", paper.get().target.get().asFile)
            file(".minecraft-version", server.minecraft)
            // Little to generate and little to send; Plugwright adds its own keys to these.
            file("server.properties", """
                level-type=minecraft:flat
                generate-structures=false
                allow-nether=false
                view-distance=4
                simulation-distance=4
            """.trimIndent() + "\n")
            // The bots chat faster than people do. Every line starts with "", so none counts as spam.
            file("spigot.yml", """
                commands:
                  enable-spam-exclusions: true
                  spam-exclusions: [""]
            """.trimIndent() + "\n")
            file("plugins/LuckPerms.jar", downloadLuckPerms.get().target.get().asFile)
            file("plugins/LibertyBans.jar", libertyBans.get().target.get().asFile)
            file("plugins/Deportation.jar", deportationJarOverride.orNull ?: deportationJar.get().archiveFile.get().asFile)
            file("plugins/DeportationE2eProbe.jar", tasks.jar.get().archiveFile.get().asFile)
            file("plugins/Deportation/config.yml", """
                # A comment the plugin must leave alone.
                deportation-group: "deported"
                database:
                  hostname: "127.0.0.1"
                  port: $databasePort
                  database: "deportation_${server.name}"
                  username: "root"
                  password: "root"
                  arguments: "?sslMode=trust&createDatabaseIfNotExist=true"
            """.trimIndent() + "\n")
        }
    }

    // Plugwright registers its tasks late, so they are matched by name.
    tasks.matching { it.name == "plugwrightProvision$suffix" }.configureEach {
        dependsOn(paper, libertyBans, downloadLuckPerms, deportationJar, tasks.jar)
    }
}

// One task for each server, and one for all of them.
fun runsSpecs(task: Task) = task.name.startsWith("plugwrightTest")
fun startsServer(task: Task) = runsSpecs(task) || task.name.startsWith("plugwrightRunServer")

tasks.matching(::startsServer).configureEach { dependsOn(startE2eDb) }
tasks.matching(::runsSpecs).configureEach { finalizedBy(stopE2eDb) }

tasks.matching { it.name.startsWith("plugwright") }.configureEach {
    notCompatibleWithConfigurationCache("plugwright keeps a reference to the Project")
}

// Checked once the task graph is known, so a run without the EULA stops before anything downloads.
gradle.taskGraph.whenReady {
    if (allTasks.any { it.project == project && startsServer(it) } && !acceptMinecraftEula.get()) {
        throw GradleException(
            "The test server needs the Minecraft EULA (https://aka.ms/MinecraftEULA) accepted. " +
                "Pass -PacceptMinecraftEula=true to accept it for this run."
        )
    }
}
