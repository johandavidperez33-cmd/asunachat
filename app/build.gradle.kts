plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Número de versión: lo pone GitHub en cada fabricación
val numeroVersion = (System.getenv("NUMERO_VERSION") ?: "1").toInt()

android {
    namespace = "com.asuna.chat"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.asuna.chat"
        minSdk = 26
        targetSdk = 36
        versionCode = numeroVersion
        versionName = "1.$numeroVersion"
    }

    // 📱 Celulares ARM (casi todos) y x86 / x86_64 (algunas tablets, Chromebooks y emuladores).
    //    Sale un APK por tipo (más liviano) y uno "universal" con todos (el del enlace para compartir).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    // Firma fija (guardada en firma/asunachat.jks): cada versión nueva se instala encima de la anterior
    signingConfigs {
        create("fija") {
            storeFile = rootProject.file("firma/asunachat.jks")
            storePassword = "asunachat123"
            keyAlias = "asunachat"
            keyPassword = "asunachat123"
            storeType = "jks"
        }
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        debug { signingConfig = signingConfigs.getByName("fija") }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("io.getstream:stream-webrtc-android:1.3.10")   // 📞 llamadas y videollamadas
    // 🌐 Traducción en el celular
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    // 📷 Cámara propia con ajustes
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.media3:media3-transformer:1.4.1")   // 🎬 cambiar la calidad de los videos
    implementation("androidx.media3:media3-effect:1.4.1")
    implementation("androidx.media3:media3-common:1.4.1")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
}
