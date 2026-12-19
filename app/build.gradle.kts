plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Número de versión: lo pone GitHub en cada fabricación
val numeroVersion = (System.getenv("NUMERO_VERSION") ?: "1").toInt()

android {
    testOptions.unitTests.isIncludeAndroidResources = true
    namespace = "com.asuna.chat"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.asuna.chat"
        minSdk = 26
        targetSdk = 36
        versionCode = numeroVersion
        versionName = "1.$numeroVersion" + if (System.getenv("ASUNA_PRUEBA") == "1") "-prueba" else ""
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

    // 🗜️ Las librerías nativas (llamadas, traductor…) van comprimidas dentro del APK: el archivo pesa mucho menos.
    //    Android las descomprime solo al instalar.
    packaging {
        jniLibs { useLegacyPackaging = true }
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
        debug {
            signingConfig = signingConfigs.getByName("fija")
            // 🧹 Quita el código y las imágenes que no se usan (el APK pesa mucho menos). Reglas en proguard-rules.pro
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // 🛡️ Versión normal (no "de pruebas"): Play Protect desconfía menos. Misma firma: se instala encima sin reinstalar.
        release {
            signingConfig = signingConfigs.getByName("fija")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true;
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("io.coil-kt:coil:2.7.0")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
    // 📱 "_nio": NewPipeExtractor usa URLEncoder.encode(String, Charset), que no existe antes de Android 13.
    //    Sin esto YouTube falla ("No static method encode…") y la música se cierra en celulares antiguos.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("androidx.work:work-runtime:2.9.1")
    testImplementation("org.robolectric:robolectric:4.13")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("com.pierfrancescosoffritti.androidyoutubeplayer:core:12.1.0")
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
    implementation("androidx.camera:camera-video:1.3.4")
    implementation("androidx.camera:camera-extensions:1.3.4")
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")
}

// Usar el mismo proxy y almacén de certificados que Gradle para las imágenes de prueba.
tasks.withType<Test>().configureEach {
    for (key in listOf("https.proxyHost", "https.proxyPort", "javax.net.ssl.trustStore")) {
        System.getProperty(key)?.let { systemProperty(key, it) }
    }
    maxHeapSize = "2g"
}
