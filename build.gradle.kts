plugins {
    id("com.android.application") version "8.11.1" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}

// Asuna Music usa la misma versión de Media3 que el editor de vídeo.
project(":app") {
    pluginManager.withPlugin("com.android.application") {
        dependencies {
            add("implementation", "androidx.media3:media3-exoplayer:1.4.1")
            add("implementation", "androidx.media3:media3-session:1.4.1")
            add("testImplementation", "junit:junit:4.13.2")
            add("testImplementation", "org.json:json:20240303")
        }
    }
}
