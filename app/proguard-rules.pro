# Modelos de la API (kotlinx.serialization ya incluye sus reglas; esto es un refuerzo).
-keepclassmembers @kotlinx.serialization.Serializable class com.mangamanhwa.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.slf4j.**

# ---- Extensiones (Mihon, extensions-lib 1.6) ----
# Las extensiones se cargan en tiempo de ejecución, heredan de estas clases y las llaman por su nombre.
# Se conservan TAL CUAL (sin "allowoptimization"): R8 no puede quitarlas, renombrarlas ni sellar sus
# métodos con "final". Con "allowoptimization" (v1.0.51 y anteriores) R8 selló unos 2000 métodos, por
# ejemplo AbstractDecoder.decodeSerializableValue, y las extensiones que los sobrescriben (MangaMillion)
# cerraban la app con LinkageError. La tarea comprobarApiExtensiones vigila que no vuelva a pasar.
# El resto de la app (código propio, Compose, Room, Coil...) sigue optimizándose con normalidad.
-dontobfuscate
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-keep,allowshrinking class * extends uy.kohesive.injekt.api.FullTypeReference
-keep class eu.kanade.tachiyomi.** { public protected *; }
-keep class tachiyomi.core.** { public protected *; }
-keep class mihon.core.** { public protected *; }
-keep class androidx.preference.** { public protected *; }
-keep class kotlin.** { public protected *; }
-keep class kotlinx.coroutines.** { public protected *; }
-keep class kotlinx.serialization.** { public protected *; }
-keep class okhttp3.** { public protected *; }
-keep class okio.** { public protected *; }
-keep class org.jsoup.** { public protected *; }
-keep class rx.** { public protected *; }
-keep class app.cash.quickjs.** { public protected *; }
-keep class uy.kohesive.injekt.** { public protected *; }
-keep class com.squareup.zstd.** { public protected *; }
-keepclassmembers class * implements java.io.Serializable {
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class okhttp3.MultipartBody$Builder { *; }
-dontwarn sun.misc.**
-dontwarn rx.internal.util.**
-dontwarn org.jspecify.**
-dontwarn javax.annotation.**
-dontwarn com.google.re2j.**
-keepclassmembers class rx.internal.util.unsafe.*ArrayQueue*Field* {
   long producerIndex;
   long consumerIndex;
}
-keepclassmembers class rx.internal.util.unsafe.BaseLinkedQueueProducerNodeRef {
    rx.internal.util.atomic.LinkedQueueNode producerNode;
}
-keepclassmembers class rx.internal.util.unsafe.BaseLinkedQueueConsumerNodeRef {
    rx.internal.util.atomic.LinkedQueueNode consumerNode;
}
