// The version-independent code (see docs/porting.md). Each version compiles these sources into its
// own jar; this project only builds them on their own, against the oldest libraries any version
// ships (1.8.9's Gson and Log4j), so a Minecraft or newer-library call here fails the build.
plugins {
    `java-library`
}

val twelvemonkeysVersion = project.property("twelvemonkeys_version") as String

repositories {
    mavenCentral()
    maven("https://maven.fabricmc.net")
}

dependencies {
    compileOnly("com.google.code.gson:gson:2.2.4")
    compileOnly("org.apache.logging.log4j:log4j-api:2.0-beta9")
    compileOnly("net.fabricmc:fabric-loader:0.19.5")
    compileOnly("com.twelvemonkeys.imageio:imageio-webp:$twelvemonkeysVersion") { isTransitive = false }
    compileOnly("com.twelvemonkeys.imageio:imageio-core:$twelvemonkeysVersion") { isTransitive = false }
}

tasks.withType<JavaCompile>().configureEach {
    // The lowest Java any version runs on.
    options.release = 21
    options.encoding = "UTF-8"
}
