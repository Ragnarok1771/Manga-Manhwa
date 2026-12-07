# Modelos de la API (kotlinx.serialization ya incluye sus reglas; esto es un refuerzo).
-keepclassmembers @kotlinx.serialization.Serializable class com.mangamanhwa.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.slf4j.**

# ---- Extensiones (Mihon, extensions-lib 1.6) ----
# Las extensiones se cargan en tiempo de ejecución y llaman a estas clases por su nombre:
# no se pueden renombrar ni quitar aunque la app no las use. (Reglas tomadas de Mihon.)
-dontobfuscate
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-keep,allowshrinking class * extends uy.kohesive.injekt.api.FullTypeReference
-keep class eu.kanade.tachiyomi.** { public protected *; }
-keep class tachiyomi.core.** { public protected *; }
-keep class mihon.core.** { public protected *; }
-keep,allowoptimization class androidx.preference.** { public protected *; }
-keep,allowoptimization class kotlin.** { public protected *; }
-keep,allowoptimization class kotlinx.coroutines.** { public protected *; }
-keep,allowoptimization class kotlinx.serialization.** { public protected *; }
-keep,allowoptimization class okhttp3.** { public protected *; }
-keep,allowoptimization class okio.** { public protected *; }
-keep,allowoptimization class org.jsoup.** { public protected *; }
-keep,allowoptimization class rx.** { public protected *; }
-keep,allowoptimization class app.cash.quickjs.** { public protected *; }
-keep,allowoptimization class uy.kohesive.injekt.** { public protected *; }
-keep,allowoptimization class com.squareup.zstd.** { public protected *; }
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
