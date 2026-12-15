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
            // The workflow passes the full URL, including /snapshots or /releases. The default cannot resolve,
            // so a publish without deployUrl fails instead of going somewhere unintended.
            name = "deploy"
            url = uri(providers.gradleProperty("deployUrl").getOrElse("https://example.invalid"))
            credentials {
                username = providers.gradleProperty("deployUsername").orNull
                password = providers.gradleProperty("deployPassword").orNull
            }
        }
    }
    afterEvaluate {
        publications.withType<MavenPublication> {
            pom {
                url.set("https://github.com/MCCitiesNetwork/Deportation")
                developers {
                    developer {
                        id.set("MCCitiesNetwork")
                        name.set("MinecraftCitiesNetwork")
                    }
                }
                scm {
                    connection.set("scm:git:git://github.com/MCCitiesNetwork/Deportation.git")
                    developerConnection.set("scm:git:ssh://github.com/MCCitiesNetwork/Deportation.git")
                    url.set("https://github.com/MCCitiesNetwork/Deportation")
                }
            }
        }
    }
}
