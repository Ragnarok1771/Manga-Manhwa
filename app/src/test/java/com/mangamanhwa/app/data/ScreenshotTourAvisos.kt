package com.mangamanhwa.app.data

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.mangamanhwa.app.data.download.BatchProgress
import com.mangamanhwa.app.data.download.DownloadBatch
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadNotifier
import com.mangamanhwa.app.data.download.DownloadState
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Capturas de los avisos de descarga de M1.2: el aviso que construye [DownloadNotifier], dibujado con las
 * plantillas de notificación de Android 15 (Robolectric). Es el aviso real de la app, pero **no** una
 * captura del teléfono: la barra de notificaciones de cada marca lo enmarca a su manera.
 * Obras inventadas. Uso: ./gradlew :app:testDebugUnitTest --tests '*ScreenshotTourAvisos*' -Dscreenshots=/ruta
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-night-xxhdpi")
class ScreenshotTourAvisos {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val outDir = System.getProperty("screenshots")?.let { File(it).apply { mkdirs() } }
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    private val batch get() = DownloadBatch(context)

    private fun row(work: String, title: String, n: Int, state: DownloadState, pagesDone: Int = 0, pageCount: Int = 0) = DownloadEntity(
        chapterId = "$work-$n", mangaId = work, mangaTitle = title, coverUrl = null, originalLanguage = "ko",
        chapterNumber = "$n", chapterVolume = null, chapterTitle = null, language = "es", groups = "",
        publishedAt = null, state = state.name, pagesDone = pagesDone, pageCount = pageCount, createdAt = 0,
    )

    private fun render(name: String, rows: List<DownloadEntity>, paused: Boolean = false, online: Boolean = true, unmetered: Boolean = true, auto: Boolean = false) {
        manager.cancelAll()
        context.getSharedPreferences("download_batch", 0).edit().clear().commit()
        val all = if (auto) rows.map { it.copy(auto = true) } else rows
        batch.add(all.map { it.chapterId }, active = false)
        val progress = BatchProgress.of(all, all.mapTo(HashSet()) { it.chapterId }, paused, online, unmetered, wifiOnly = true)
        DownloadNotifier.render(context, progress, DownloadNotices(), batch)
        val n = shadowOf(manager).activeNotifications.maxByOrNull { it.postTime }?.notification
        assertNotNull(name, n)
        save(name, n!!)
    }

    private fun save(name: String, n: Notification) {
        // En las pruebas el reloj es simulado («dentro de 57 años»): en el móvil pone la hora de verdad.
        val builder = Notification.Builder.recoverBuilder(context, n).setShowWhen(false)
        val views = builder.createBigContentView() ?: builder.createContentView()
        val density = context.resources.displayMetrics.density
        val width = (380 * density).toInt()
        val pad = (12 * density).toInt()
        val host = FrameLayout(context).apply { setPadding(pad, pad, pad, pad); setBackgroundColor(0xFF2B2930.toInt()) }
        host.addView(views.apply(context, host))
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        val dir = outDir ?: return
        val bitmap = Bitmap.createBitmap(host.measuredWidth, host.measuredHeight, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("Captura: $name")
    }

    @Test fun avisos() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        DownloadNotifier.watchEnabled = false
        val swords = "Espadas de Ceniza"
        // Descargando: 37 de 200, el 38 a medias.
        val big = (1..200).map { i ->
            when {
                i <= 37 -> row("w1", swords, i, DownloadState.DONE)
                i == 38 -> row("w1", swords, i, DownloadState.RUNNING, pagesDone = 4, pageCount = 12)
                else -> row("w1", swords, i, DownloadState.QUEUED)
            }
        }
        render("aviso-descargando", big)
        // Varias obras a la vez.
        val several = (1..6).map { row("w1", swords, it, if (it <= 4) DownloadState.DONE else DownloadState.QUEUED) } +
            (1..5).map { row("w2", "El Faro del Norte", it, if (it == 1) DownloadState.RUNNING else DownloadState.QUEUED, 7, 20) } +
            (1..3).map { row("w3", "Kirin de Jade", it, DownloadState.QUEUED) }
        render("aviso-varias-obras", several)
        // En pausa (botón Reanudar).
        render("aviso-en-pausa", big.map { if (it.downloadState != DownloadState.DONE) it.copy(state = DownloadState.PAUSED_USER.name, pagesDone = 0) else it }, paused = true)
        // Automáticas sin Wi-Fi: esperando Wi-Fi.
        render(
            "aviso-esperando-wifi",
            (1..10).map { row("w3", "Kirin de Jade", it, if (it <= 3) DownloadState.DONE else DownloadState.PAUSED_NETWORK) },
            online = true, unmetered = false, auto = true,
        )
        // Terminado: resumen.
        render("aviso-completado", (1..30).map { row("w1", swords, it, DownloadState.DONE) })
        // Terminado con errores.
        render("aviso-con-errores", (1..30).map { row("w1", swords, it, if (it in setOf(12, 19)) DownloadState.FAILED else DownloadState.DONE) })
        DownloadNotifier.watchEnabled = true
    }
}
