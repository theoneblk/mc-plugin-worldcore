plugins {
    id("pl.allegro.tech.build.axion-release") version "1.21.5"
}

scmVersion {
    tag {
        prefix.set("v")
        initialVersion({ _, _ -> "1.0.0" })
    }
    versionCreator("simple")
}

val pluginVersion = providers.gradleProperty("releaseVersion").orNull ?: scmVersion.version

val paperApiVersion = providers.gradleProperty("paperApiVersion")
    .orElse("26.1.+")
    .get()

val paperApiTarget = providers.gradleProperty("paperApiTarget")
    .orElse("26.1")
    .get()

val javaVersion = providers.gradleProperty("javaVersion")
    .orElse("25")
    .get()
    .toInt()

// Not shaded: Paper downloads it at startup through `libraries` in plugin.yml, which is
// filled in with this version when the jar is built.
val h2Version = "2.6.260"

val mockitoVersion = "5.23.0"
val junitVersion = "5.13.4"

// One for each Paper version, such as 1.0.0-26.4 or 1.0.0-26.4-SNAPSHOT. Plugins use the one for
// their own target. Maven only treats a version as a snapshot when -SNAPSHOT comes last.
val publishedVersion = pluginVersion.removeSuffix("-SNAPSHOT") + "-$paperApiTarget" +
    if (pluginVersion.endsWith("-SNAPSHOT")) "-SNAPSHOT" else ""

// Read by the module build scripts through `by rootProject.extra`.
extra["paperApiVersion"] = paperApiVersion
extra["paperApiTarget"] = paperApiTarget
extra["publishedVersion"] = publishedVersion
extra["h2Version"] = h2Version
extra["mockitoVersion"] = mockitoVersion
extra["junitVersion"] = junitVersion

// The package registry of the Forgejo server running this build. Null outside Forgejo Actions, where
// nothing is read from or published to it.
val forgejoPackages = providers.environmentVariable("FORGEJO_SERVER_URL")
    .zip(providers.environmentVariable("FORGEJO_REPOSITORY_OWNER")) { url, owner ->
        "$url/api/packages/$owner/maven"
    }
    .orNull

allprojects {
    group = "dev.example.worldcore"
    version = pluginVersion

    repositories {
        maven("https://repo.papermc.io/repository/maven-public/")
        mavenCentral()
        // VaultUnlocked's API is published only here.
        exclusiveContent {
            forRepository { maven("https://repo.codemc.io/repository/creatorfromhell/") }
            filter { includeGroup("net.milkbowl.vault") }
        }
        // Packages from the Forgejo registry. Reading needs a token only while the Forgejo account is
        // not public, so one is sent only when it is set.
        if (forgejoPackages != null) {
            exclusiveContent {
                forRepository {
                    maven(forgejoPackages) {
                        val token = providers.environmentVariable("PACKAGES_TOKEN").orNull
                        if (!token.isNullOrBlank()) {
                            credentials(HttpHeaderCredentials::class) {
                                name = "Authorization"
                                value = "token $token"
                            }
                            authentication { create<HttpHeaderAuthentication>("header") }
                        }
                    }
                }
                filter { includeGroupAndSubgroups("dev.example") }
            }
        }
    }

    // `make build-all` runs one Gradle build per Paper target in parallel, so each target gets
    // its own build directory. Without the property, output stays in build/.
    providers.gradleProperty("paperApiTarget").orNull?.let { target ->
        layout.buildDirectory.set(layout.projectDirectory.dir("build/$target"))
    }
}

subprojects {
    apply(plugin = "java")

    extensions.configure<JavaPluginExtension> {
        toolchain.languageVersion.set(JavaLanguageVersion.of(javaVersion))
    }

    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(javaVersion)
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
    }

    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            if (forgejoPackages != null) {
                repositories {
                    maven(forgejoPackages) {
                        name = "Forgejo"
                        credentials(HttpHeaderCredentials::class) {
                            name = "Authorization"
                            value = "token ${providers.environmentVariable("PACKAGES_TOKEN").orNull}"
                        }
                        authentication { create<HttpHeaderAuthentication>("header") }
                    }
                }
            }
        }

        // Forgejo refuses to replace a release, so only the build of a tag may publish one. Without
        // this, a master build of a commit that is already tagged would race the build of the tag.
        val mayPublish = publishedVersion.endsWith("-SNAPSHOT") ||
            providers.environmentVariable("FORGEJO_REF_TYPE").orNull == "tag"
        tasks.withType<PublishToMavenRepository>().configureEach {
            onlyIf("the version is a snapshot or this is the build of a tag") { mayPublish }
        }
    }
}
