pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()

        maven("https://maven.fabricmc.net")
        maven("https://maven.ornithemc.net/releases")
        maven("https://maven.ornithemc.net/snapshots")
    }
}

rootProject.name = "Clientmetics"

// core: plain Java shared by every version (no Minecraft). compose: the wardrobe UI, compiled into
// each version against that version's PolyCompose. See docs/porting.md.
include("core")
include("versions:1.8.9")
include("versions:modern")
