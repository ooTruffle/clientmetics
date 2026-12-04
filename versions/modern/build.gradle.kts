val modName = project.property("mod_name") as String
val modId = project.property("mod_id") as String
val modVersion = project.property("mod_version") as String
val modDescription = project.property("mod_description") as String
val modArchivesName = project.property("mod_archives_name") as String
val baseGroup = project.property("base_group") as String

val javaVersion = project.property("java_version") as String
val minecraftVersion = project.property("minecraft_version") as String
val fabricLoaderVersion = project.property("fabric_loader_version") as String
val fabricApiVersion = project.property("fabric_api_version") as String
val twelvemonkeysVersion = project.property("twelvemonkeys_version") as String
val oneconfigVersion = project.property("oneconfig_version") as String
val polycomposeVersion = project.property("polycompose_version") as String
val kotlinVersion = project.property("kotlin_version") as String
val fabricKotlinVersion = project.property("fabric_kotlin_version") as String

group = baseGroup
version = "$modVersion+$minecraftVersion"

plugins {
    // 26.x ships unobfuscated, so this is Loom without remapping (no intermediary, no mappings).
    id("net.fabricmc.fabric-loom")
    kotlin("jvm")
    kotlin("plugin.compose")
}

repositories {
    mavenCentral()
    google()
    maven("https://repo.polyfrost.org/releases")
    maven("https://repo.polyfrost.org/snapshots")
    maven("https://redirector.kotlinlang.org/maven/compose-dev")
    maven("https://central.sonatype.com/repository/maven-snapshots")
    // OneConfig's Compose/androidx dependency tree lives here.
    maven("https://maven.cloverclient.com/releases")
    maven("https://repo.papermc.io/repository/maven-public/")
}

base {
    archivesName.set("$modArchivesName-$modVersion-${minecraftVersion}_fabric")
}

loom {
    runConfigs.remove(runConfigs["server"])
}

// The shared code (core/) and the UI (compose/: the wardrobe and the OneConfig page, built against
// this version's PolyCompose and OneConfig) are compiled into this jar like our own.
sourceSets.main {
    java.srcDir(rootProject.file("core/src/main/java"))
    java.srcDir(rootProject.file("compose/src/main/java"))
    resources.srcDir(rootProject.file("core/src/main/resources"))
}
kotlin.sourceSets.named("main") {
    kotlin.srcDir(rootProject.file("compose/src/main/kotlin"))
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:$fabricLoaderVersion")
    implementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")

    // As on 1.8.9: PolyCompose is required (it draws the wardrobe); OneConfig is optional and only
    // adds the settings page and /clientmetics. Dev runs leave OneConfig out unless
    // -Pclientmetics.devOneConfig=true is passed.
    val devOneConfig = providers.gradleProperty("clientmetics.devOneConfig").orNull == "true"
    implementation("org.polyfrost:polycompose-$minecraftVersion-fabric:$polycomposeVersion")
    if (devOneConfig) {
        implementation("org.polyfrost.oneconfig:$minecraftVersion-fabric:$oneconfigVersion")
    } else {
        compileOnly("org.polyfrost.oneconfig:$minecraftVersion-fabric:$oneconfigVersion") { isTransitive = false }
    }
    for (module in arrayOf("config", "config-impl", "utils", "ui", "notifications")) {
        if (devOneConfig) {
            implementation("org.polyfrost.oneconfig:$module:$oneconfigVersion")
        } else {
            compileOnly("org.polyfrost.oneconfig:$module:$oneconfigVersion") { isTransitive = false }
        }
    }
    compileOnly("org.jetbrains.kotlin:kotlin-stdlib:$kotlinVersion")
    // PolyCompose runs on fabric-language-kotlin; a real install has it, dev runs need it here.
    localRuntime("net.fabricmc:fabric-language-kotlin:$fabricKotlinVersion")

    // WebP decoding for Lunar's textures; nested in our jar like on 1.8.9.
    for (artifact in listOf(
        "com.twelvemonkeys.imageio:imageio-webp",
        "com.twelvemonkeys.imageio:imageio-core",
        "com.twelvemonkeys.imageio:imageio-metadata",
        "com.twelvemonkeys.common:common-lang",
        "com.twelvemonkeys.common:common-io",
        "com.twelvemonkeys.common:common-image",
    )) {
        implementation("$artifact:$twelvemonkeysVersion") { isTransitive = false }
        include("$artifact:$twelvemonkeysVersion")
    }
}

tasks.processResources {
    val props = mapOf(
        "mod_id" to modId,
        "mod_name" to modName,
        "mod_version" to modVersion,
        "mod_description" to modDescription,
        "base_group" to baseGroup,
        "java_version" to javaVersion,
        "minecraft_version" to minecraftVersion,
        "fabric_loader_version" to fabricLoaderVersion,
    )
    inputs.properties(props)
    filesMatching(listOf("fabric.mod.json", "mixins.$modId.json")) {
        expand(props)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = javaVersion.toInt()
    options.encoding = "UTF-8"
}

java {
    withSourcesJar()
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(javaVersion))
    }
}

kotlin {
    jvmToolchain(javaVersion.toInt())
}

tasks.jar {
    inputs.property("archivesName", base.archivesName)
}

// See the 1.8.9 build: an unexpanded fabric.mod.json in a sources jar breaks mod discovery.
tasks.named<org.gradle.api.tasks.bundling.Jar>("sourcesJar") {
    exclude("fabric.mod.json", "mixins.*.json")
}
