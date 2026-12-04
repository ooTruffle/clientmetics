// Each build lives in its own project (core, versions/1.8.9, versions/modern). The plugins are
// declared here once so every project shares one classloader for them.
plugins {
    id("net.fabricmc.fabric-loom-remap") version "1.19-SNAPSHOT" apply false
    id("net.fabricmc.fabric-loom") version "1.19-SNAPSHOT" apply false
    id("ploceus") version "1.19-SNAPSHOT" apply false
    kotlin("jvm") version "2.4.21" apply false
    kotlin("plugin.compose") version "2.4.21" apply false
}
