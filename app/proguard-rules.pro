# 🧹 R8: quita el código que la app no usa para que el APK pese menos.
# Reglas prudentes: no se cambian nombres (más fácil leer los fallos) y se protegen las librerías
# que buscan clases por su nombre mientras corren.
-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable,Exceptions

# La app completa
-keep class com.asuna.chat.** { *; }

# 📞 Llamadas (WebRTC usa código nativo que llama a Java por nombre)
-keep class org.webrtc.** { *; }
-keep class io.getstream.webrtc.** { *; }

# 🎵 YouTube / NewPipe (usa Rhino, un intérprete de JavaScript que trabaja por reflexión)
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.pierfrancescosoffritti.androidyoutubeplayer.** { *; }

# 🌐 Traductor (ML Kit) y componentes de Google
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }

# Clases que esas librerías mencionan pero que no existen en Android: se ignoran
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn org.mozilla.javascript.**
-dontwarn org.schabi.newpipe.**
-dontwarn org.jsoup.**
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.checkerframework.**
-dontwarn kotlinx.coroutines.debug.**
