plugins {
    java
    id("com.gradleup.shadow") version "9.3.1"
}

group = "net.minecraftcitiesnetwork"
version = "2.0.0"

val targetJavaVersion = 21

repositories {
    mavenCentral()
    maven {
        name = "papermc-repo"
        url = uri("https://repo.papermc.io/repository/maven-public/")
    }
    maven {
        name = "arim-lesser-gpl3"
        url = uri("https://mvn-repo.arim.space/lesser-gpl3/")
    }
    maven {
        name = "arim-gpl3"
        url = uri("https://mvn-repo.arim.space/gpl3/")
    }
    maven {
        name = "arim-affero-gpl3"
        url = uri("https://mvn-repo.arim.space/affero-gpl3/")
    }
    maven {
        name = "lucko"
        url = uri("https://repo.lucko.me/repository/maven-public/")
    }
}

dependencies {
    // Paper provides Adventure + MiniMessage transitively; never bundle them.
    compileOnly("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    compileOnly("org.jetbrains:annotations:26.0.2-1")

    // External plugin APIs - provided at runtime
    compileOnly("space.arim.libertybans:bans-api:1.1.1")
    compileOnly("net.luckperms:api:5.4")

    // Command framework
    implementation("org.incendo:cloud-paper:2.0.0")

    // Persistence. MyBatis supplies its own PooledDataSource, so there is no separate
    // connection pool: pool concurrency is bounded by ExecutorState's fixed DB pool.
    implementation("org.mybatis:mybatis:3.5.19")
    implementation("org.mariadb.jdbc:mariadb-java-client:3.5.6")

    // Configuration
    implementation("org.spongepowered:configurate-yaml:4.2.0")

    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("io.papermc.paper:paper-api:1.21.8-R0.1-SNAPSHOT")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(targetJavaVersion))
}

tasks {
    compileJava {
        options.release.set(targetJavaVersion)
        options.encoding = "UTF-8"
        options.isFork = true
        options.isDeprecation = true
    }

    test {
        useJUnitPlatform()
    }

    // shadowJar uses an empty classifier so the distributable is Deportation-<version>.jar.
    // Without a classifier here the thin `jar` task would write to that exact same
    // path, and whichever task ran last would win - occasionally shipping a 70 KB
    // jar with no bundled libraries.
    jar {
        archiveClassifier.set("thin")
    }

    shadowJar {
        archiveBaseName.set("Deportation")
        archiveClassifier.set("")

        // Everything bundled gets relocated; everything compileOnly is left untouched.
        val base = "net.minecraftcitiesnetwork.deportation.libraries"
        relocate("org.mariadb", "${base}.org.mariadb")
        relocate("org.mybatis", "${base}.org.mybatis")
        relocate("org.apache.ibatis", "${base}.org.apache.ibatis")
        relocate("org.incendo.cloud", "${base}.org.incendo.cloud")
        relocate("org.jetbrains.annotations", "${base}.org.jetbrains.annotations")
        relocate("org.intellij.lang", "${base}.org.intellij.lang")
        // Configurate and its geantyref transitive. No org.yaml relocation: configurate-yaml
        // 4.2.0 already shades snakeyaml internally as
        // org.spongepowered.configurate.yaml.internal.snakeyaml, so the org.spongepowered
        // relocation covers it and a separate org.yaml rule would match nothing.
        relocate("org.spongepowered", "${base}.org.spongepowered")
        relocate("io.leangen.geantyref", "${base}.io.leangen.geantyref")
        // net.kyori:option arrives via configurate-core and Paper ships its own copy, so an
        // unrelocated bundle is the same LinkageError hazard as bundling Adventure. Relocate this
        // package ONLY - net.kyori.adventure must stay untouched so Paper's copy is used.
        relocate("net.kyori.option", "${base}.net.kyori.option")

        mergeServiceFiles()
    }

    processResources {
        val projectVersion = version
        filesMatching("paper-plugin.yml") {
            expand("version" to projectVersion)
        }
    }

    build {
        dependsOn(shadowJar)
    }
}
