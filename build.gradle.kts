// Video Player: a client-side Fabric mod.
// Build with:  ./gradlew build
plugins {
    id("net.fabricmc.fabric-loom-remap") version "1.15-SNAPSHOT"
}

group = "me.bright"
version = "1.4.0"

base {
    archivesName.set("Emperium-Media-Player")
}

repositories {
    mavenCentral()
    exclusiveContent {
        forRepository {
            maven {
                name = "DimasKama"
                url = uri("https://maven.dimaskama.net/releases")
            }
        }
        filter {
            includeGroup("net.dimaskama")
        }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:1.21.11")
    mappings(loom.officialMojangMappings())
    modImplementation("net.fabricmc:fabric-loader:0.18.4")
    modImplementation("net.fabricmc.fabric-api:fabric-api:0.141.1+1.21.11")

    // Web links open in MCEF Modern's embedded Chromium. It is bundled inside
    // the jar (jar-in-jar), so players don't install it separately; a newer
    // MCEF Modern in the mods folder replaces the bundled one. LGPL-2.1: see
    // src/main/resources/videoplayer/THIRD_PARTY_NOTICES.md.
    val mcef = "net.dimaskama:mcef-modern:0.3.3+mc1.21.11.jcef146.0.10"
    modCompileOnly(mcef) {
        isTransitive = false
    }
    include(mcef)
    compileOnly("me.friwi:jcef-api:jcef-d3de827+cef-146.0.10+g8219561+chromium-146.0.7680.179")
    // For the mixin that adds Chromium start-up flags to MCEF Modern.
    compileOnly("me.friwi:jcefmaven:146.0.10")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") {
        expand("version" to project.version)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.encoding = "UTF-8"
}
