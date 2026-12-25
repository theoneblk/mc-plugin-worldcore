plugins {
    java
    `maven-publish`
    id("com.modrinth.minotaur") version "2.10.0"
}

val paperApiVersion = rootProject.extra["paperApiVersion"] as String
val paperApiTarget = rootProject.extra["paperApiTarget"] as String
val h2Version = rootProject.extra["h2Version"] as String
val mockitoVersion = rootProject.extra["mockitoVersion"] as String
val junitVersion = rootProject.extra["junitVersion"] as String

dependencies {
    implementation(project(":worldcore-api"))
    compileOnly("io.papermc.paper:paper-api:$paperApiVersion")
    compileOnly("com.h2database:h2:$h2Version")

    testImplementation("io.papermc.paper:paper-api:$paperApiVersion")
    testImplementation("com.h2database:h2:$h2Version")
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

// The jar that CI already published to Forgejo, so that Modrinth gets the same file. Detached, because
// a configuration of this project would resolve these coordinates to the project itself.
val publishedJar = configurations.detachedConfiguration(
    dependencies.create("$group:$name:${rootProject.extra["publishedVersion"]}@jar")
)

// Run by the CI build of a tag, which also sets MODRINTH_TOKEN.
modrinth {
    projectId.set(providers.environmentVariable("MODRINTH_PROJECT_ID"))
    versionNumber.set(rootProject.extra["publishedVersion"] as String)
    versionType.set(if (paperApiVersion.endsWith("-stable")) "release" else "beta")
    changelog.set("")
    uploadFile.set(provider { publishedJar.singleFile })
    autoAddDependsOn.set(false) // it would download the jar in every build
    // Every Minecraft version this jar supports, separated by commas.
    gameVersions.set(
        providers.gradleProperty("modrinthGameVersions").orElse(paperApiTarget).map { it.split(",") }
    )
    loaders.set(listOf("paper"))
}

tasks.modrinth {
    setDependsOn(emptyList<Any>()) // Minotaur adds assemble, but nothing needs to be built
}

// Times base region lookups. Run with ./gradlew :worldcore-plugin:lookupBenchmark. Not a test.
tasks.register<JavaExec>("lookupBenchmark") {
    group = "verification"
    description = "Times base region lookups on 5,000 regions."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("dev.example.worldcore.service.LookupBenchmark")
}
