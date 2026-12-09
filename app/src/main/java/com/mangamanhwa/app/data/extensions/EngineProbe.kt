package com.mangamanhwa.app.data.extensions

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/**
 * Comprueba el motor de extensiones con la sonda (una extensión de prueba que va dentro del APK, en
 * assets/sonda/sonda.jar; ver src/sonda). La carga con el mismo cargador de clases que las extensiones:
 *
 * 1. Compatibilidad: cada prueba de la sonda hereda o usa una parte de la API compartida. En una
 *    compilación como la v1.0.51 (R8 había sellado métodos) la primera fallaba con LinkageError.
 * 2. Contención: provoca a propósito un NoClassDefFoundError (a) dentro de la frontera de las
 *    extensiones y (b) en un interceptor que se ejecuta en un hilo de OkHttp, como el cierre de la
 *    v1.0.51. Shiori debe convertirlos en un error normal y seguir abierta.
 *
 * Cada línea empieza por OK, AVISO o FALLO; también se escriben en el registro del sistema (etiqueta
 * [TAG]) para la prueba automática en el emulador.
 */
class EngineProbe(private val context: Context, private val catalog: ExtensionCatalog) {

    suspend fun run(): String = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        val loader = try {
            delegateLastClassLoader(copySonda().absolutePath, context.classLoader)
        } catch (e: Exception) {
            lines += "FALLO No se pudo preparar la sonda: $e"
            return@withContext finish(lines)
        }

        // 1. Compatibilidad de la API compartida.
        try {
            val sonda = Class.forName("shiori.sonda.Sonda", true, loader)
            val text = sonda.getMethod("ejecutar", Context::class.java).invoke(null, context) as String
            lines += text.lines().filter { it.isNotBlank() }
        } catch (e: java.lang.reflect.InvocationTargetException) {
            lines += "FALLO La sonda falló: ${e.cause ?: e}"
        } catch (e: LinkageError) {
            lines += "FALLO La sonda no se pudo cargar: $e"
        } catch (e: Exception) {
            lines += "FALLO La sonda no se pudo cargar: $e"
        }

        // 2a. Contención dentro de la frontera de las extensiones.
        lines += try {
            catalog.guarded(PROBE_SOURCE, ExtOp.CHECK, "Prueba de contención") {
                Class.forName("shiori.sonda.CargaRota", true, loader).getDeclaredConstructor().newInstance()
            }
            "FALLO Contención: la clase rota se cargó (debía fallar)"
        } catch (e: IOException) {
            val cause = generateSequence<Throwable>(e) { it.cause }.firstOrNull { it is LinkageError }
            if (cause != null) {
                "OK   Contención: ${cause.javaClass.simpleName} convertido en un error de la fuente"
            } else {
                "FALLO Contención: error inesperado $e"
            }
        }

        // 2b. Contención en un hilo de OkHttp (lo que cerró la app en la v1.0.51).
        lines += try {
            val broken = Class.forName("shiori.sonda.InterceptorRoto", true, loader)
                .getDeclaredConstructor().newInstance() as Interceptor
            val client = ExtensionHost.network.client.newBuilder().addInterceptor(broken).build()
            val outcome = withTimeoutOrNull(15_000) { enqueue(client.newCall(Request.Builder().url("http://127.0.0.1:9/").build())) }
            when {
                outcome == null -> "FALLO Contención en red: la petición no terminó"
                outcome is IOException && generateSequence<Throwable>(outcome) { it.cause }.any { it is LinkageError } ->
                    "OK   Contención en red: el LinkageError del interceptor llegó como error de red, sin cerrar la app"
                outcome is IOException -> "AVISO Contención en red: error de red sin la causa esperada ($outcome)"
                else -> "FALLO Contención en red: resultado inesperado"
            }
        } catch (e: Exception) {
            "FALLO Contención en red: $e"
        }
        finish(lines)
    }

    /** Lanza la petición en los hilos de OkHttp y devuelve el error recibido (o null si respondió). */
    private suspend fun enqueue(call: Call): Throwable? = suspendCancellableCoroutine { cont ->
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resume(e)
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
                if (cont.isActive) cont.resume(null)
            }
        })
        cont.invokeOnCancellation { call.cancel() }
    }

    private fun finish(lines: List<String>): String {
        val failed = lines.count { it.startsWith("FALLO") }
        val summary = if (failed == 0) "SONDA: OK (${lines.size} pruebas)" else "SONDA: FALLO ($failed de ${lines.size})"
        (lines + summary).forEach { Log.i(TAG, it) }
        return (listOf(summary) + lines).joinToString("\n")
    }

    /** Copia la sonda a una carpeta privada, de solo lectura (Android no carga código que se pueda modificar). */
    private fun copySonda(): File {
        val dir = File(context.codeCacheDir, "sonda").apply { mkdirs() }
        val version = runCatching {
            androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
        }.getOrDefault(0L)
        val file = File(dir, "sonda-$version-${com.mangamanhwa.app.BuildConfig.VERSION_NAME}.jar")
        if (!file.exists()) {
            dir.listFiles().orEmpty().forEach { it.setWritable(true); it.delete() }
            context.assets.open("sonda/sonda.jar").use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        file.setReadOnly()
        return file
    }

    companion object {
        const val TAG = "ShioriSonda"
        /** Fuente ficticia: la contención de la prueba no se anota en ninguna extensión real. */
        private const val PROBE_SOURCE = -1L
    }
}
