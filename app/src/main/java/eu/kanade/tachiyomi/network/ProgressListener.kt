// Adaptado de Mihon (https://github.com/mihonapp/mihon), licencia Apache 2.0.
// API para extensiones compatibles (extensions-lib 1.6).
package eu.kanade.tachiyomi.network

interface ProgressListener {
    fun update(bytesRead: Long, contentLength: Long, done: Boolean)
}
