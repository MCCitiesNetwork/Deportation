// Applied only by the modules other plugins compile against. deploy.yml passes the repository.
plugins {
    `maven-publish`
    `java-library`
}

java {
    withSourcesJar()
    withJavadocJar()
}

publishing {
    repositories {
        maven {
            // The network's repository, as in its other plugins: the version picks snapshots or releases.
            // -PdeployUrl=<url> publishes somewhere else.
            name = "deploy"
            val snapshot = version.toString().endsWith("-SNAPSHOT")
            val defaultUrl = "https://maven.minecraftcitiesnetwork.com/" + if (snapshot) "snapshots" else "releases"
            url = uri(providers.gradleProperty("deployUrl").getOrElse(defaultUrl))
            credentials {
                username = providers.gradleProperty("deployUsername").orNull
                password = providers.gradleProperty("deployPassword").orNull
            }
        }
    }
    afterEvaluate {
        publications.withType<MavenPublication> {
            pom {
                url.set("https://github.com/MCCitiesNetwork/deportation")
                developers {
                    developer {
                        id.set("MCCitiesNetwork")
                        name.set("MinecraftCitiesNetwork")
                    }
                }
                scm {
                    connection.set("scm:git:git://github.com/MCCitiesNetwork/deportation.git")
                    developerConnection.set("scm:git:ssh://github.com/MCCitiesNetwork/deportation.git")
                    url.set("https://github.com/MCCitiesNetwork/deportation")
                }
            }
        }
    }
}
