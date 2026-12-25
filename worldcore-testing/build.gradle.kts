plugins {
    `java-library`
    `maven-publish`
}

val paperApiVersion = rootProject.extra["paperApiVersion"] as String
val h2Version = rootProject.extra["h2Version"] as String

dependencies {
    api(project(":worldcore-api"))
    api("com.h2database:h2:$h2Version") // on a server it comes with WorldCore
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            version = rootProject.extra["publishedVersion"] as String
        }
    }
}
