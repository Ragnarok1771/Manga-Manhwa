// Adaptado de Mihon (https://github.com/mihonapp/mihon), licencia Apache 2.0.
// API para extensiones compatibles (extensions-lib 1.6).
package eu.kanade.tachiyomi.util.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/** Muestra un aviso breve desde cualquier hilo (lo usan los interceptores de red). */
fun Context.toast(text: String, duration: Int = Toast.LENGTH_SHORT) {
    val app = applicationContext
    Handler(Looper.getMainLooper()).post { Toast.makeText(app, text, duration).show() }
}
