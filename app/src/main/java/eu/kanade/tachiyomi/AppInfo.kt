// Adaptado de Mihon (https://github.com/mihonapp/mihon), licencia Apache 2.0.
// API para extensiones compatibles (extensions-lib 1.6).
package eu.kanade.tachiyomi

import com.mangamanhwa.app.BuildConfig

/** Versión de la app anfitriona, por si una extensión la consulta. */
@Suppress("UNUSED")
object AppInfo {
    fun getVersionCode(): Int = BuildConfig.VERSION_CODE
    fun getVersionName(): String = BuildConfig.VERSION_NAME
}
