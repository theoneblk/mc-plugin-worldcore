plugins {
    java
    `maven-publish`
}

val paperApiVersion = rootProject.extra["paperApiVersion"] as String
val paperApiTarget = rootProject.extra["paperApiTarget"] as String
val h2Version = rootProject.extra["h2Version"] as String
val mockitoVersion = rootProject.extra["mockitoVersion"] as String
val junitVersion = rootProject.extra["junitVersion"] as String

val vaultUnlocked = "net.milkbowl.vault:VaultUnlockedAPI:2.21"

dependencies {
    implementation(project(":worldcore-api"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("com.h2database:h2:$h2Version")
    // Optional at runtime.
    compileOnly(vaultUnlocked) { isTransitive = false }

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("com.h2database:h2:$h2Version")
    testImplementation(vaultUnlocked) { isTransitive = false }
    testImplementation("org.mockito:mockito-core:$mockitoVersion")
    testImplementation("org.junit.jupiter:junit-jupiter:$junitVersion")
    testImplementation(project(":worldcore-testing"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    val properties = mapOf(
        "version" to project.version,
        "apiVersion" to paperApiTarget,
        "h2Version" to h2Version
    )
    inputs.properties(properties)
    filesMatching("plugin.yml") {
        expand(properties)
    }
}

tasks.jar {
    // The API classes ship inside the plugin jar; Paper loads them from the plugin's class loader.
    from(project(":worldcore-api").sourceSets.main.get().output)
    archiveBaseName.set("WorldCore")
    archiveClassifier.set(paperApiTarget)
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            // The jar to install on a server. It is complete, so the package lists no dependencies.
            artifact(tasks.jar) { classifier = null } // the version already names the Paper version
            version = rootProject.extra["publishedVersion"] as String
        }
    }
}

// Times base region lookups. Run with ./gradlew :worldcore-plugin:lookupBenchmark. Not a test.
tasks.register<JavaExec>("lookupBenchmark") {
    group = "verification"
    description = "Times base region lookups on 5,000 regions."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.example.worldcore.service.LookupBenchmark")
}
