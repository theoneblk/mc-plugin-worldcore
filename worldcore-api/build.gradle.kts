plugins {
    `java-library`
    `maven-publish`
}

val paperApiVersion = rootProject.extra["paperApiVersion"] as String
val junitVersion = rootProject.extra["junitVersion"] as String
val h2Version = rootProject.extra["h2Version"] as String

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    // Paper loads it for WorldCore, and with it for every plugin that uses Database.
    compileOnly("com.h2database:h2:$h2Version")

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("com.h2database:h2:$h2Version")
    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
            version = rootProject.extra["publishedVersion"] as String
        }
    }
}
