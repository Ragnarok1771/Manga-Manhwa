// Adaptado de Mihon (https://github.com/mihonapp/mihon), licencia Apache 2.0.
// API para extensiones compatibles (extensions-lib 1.6).
package eu.kanade.tachiyomi.network.interceptor

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Catches any uncaught exceptions from later in the chain and rethrows as a non-fatal
 * IOException to avoid catastrophic failure. (Shiori: also LinkageError and StackOverflowError,
 * which extensions can trigger; other VM errors such as OutOfMemoryError are not caught.)
 *
 * This should be the first interceptor in the client.
 *
 * See https://square.github.io/okhttp/4.x/okhttp/okhttp3/-interceptor/
 */
class UncaughtExceptionInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        return try {
            chain.proceed(chain.request())
        } catch (e: Exception) {
            if (e is IOException) {
                throw e
            } else {
                throw IOException(e)
            }
        } catch (e: LinkageError) {
            // Shiori: un interceptor de una extensión que no encaja con esta versión (clase o método que
            // falta o está sellado). Sin esto el error salía del hilo de OkHttp y cerraba la app entera; así
            // la petición falla con IOException y quien la pidió decide (la extensión se desactiva sola).
            throw IOException("La extensión no es compatible con esta versión de Shiori: ${e.javaClass.simpleName}", e)
        } catch (e: StackOverflowError) {
            throw IOException("La extensión falló (error interno)", e)
        }
    }
}
