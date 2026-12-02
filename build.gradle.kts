// Video Player: a client-side Fabric mod.
// Build with:  ./gradlew build
plugins {
    id("net.fabricmc.fabric-loom-remap") version "1.15-SNAPSHOT"
}

group = "me.bright"
version = "1.2.0"

base {
    archivesName.set("Video-Player")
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

    // Web links open in MCEF Modern's embedded Chromium. It is optional at
    // runtime (local files work without it), so it is only compiled against.
    modCompileOnly("net.dimaskama:mcef-modern:0.3.3+mc1.21.11.jcef146.0.10") {
        isTransitive = false
    }
    compileOnly("me.friwi:jcef-api:jcef-d3de827+cef-146.0.10+g8219561+chromium-146.0.7680.179")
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
