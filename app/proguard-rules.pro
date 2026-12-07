# Modelos de la API (kotlinx.serialization ya incluye sus reglas; esto es un refuerzo).
-keepclassmembers @kotlinx.serialization.Serializable class com.mangamanhwa.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.slf4j.**
