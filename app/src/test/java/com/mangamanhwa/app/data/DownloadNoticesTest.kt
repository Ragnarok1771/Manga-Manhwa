package com.mangamanhwa.app.data

import android.app.NotificationManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mangamanhwa.app.data.download.BatchProgress
import com.mangamanhwa.app.data.download.BatchState
import com.mangamanhwa.app.data.download.DownloadBatch
import com.mangamanhwa.app.data.download.DownloadEntity
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadNotifier
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.local.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.zip.ZipFile

/**
 * M1.2 §8-15 y §19: aviso de progreso de las descargas, acciones (Pausar, Reanudar, Cancelar) y sus
 * ajustes, con la cola real (Room en memoria) y páginas simuladas. No son comprobaciones en el móvil.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DownloadNoticesTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private lateinit var db: AppDatabase
    private lateinit var downloads: DownloadManager
    private val notices get() = DownloadNotices()
    private var connected = true
    private var wifi = true
    private var free = 10L * 1024 * 1024 * 1024
    /** Páginas pedidas; las descargas van en paralelo, así que la lista es sincronizada. */
    private val fetched: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private var onFetch: (String) -> Unit = {}

    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Before fun setUp() {
        DownloadNotifier.watchEnabled = false // Solo la cola de esta prueba.
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        downloads = newManager()
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun newManager() = DownloadManager(context, db).apply {
        pagesOf = { id -> List(4) { "https://img.test/$id/$it.jpg" } }
        bytesOf = { url -> fetched += url; onFetch(url); JPEG + url.toByteArray() }
        cachedOf = { null }
        wifiOnlyOf = { true }
        unmetered = { connected && wifi }
        online = { connected }
        freeSpace = { free }
    }

    @After fun tearDown() {
        db.close()
        DownloadNotifier.watchEnabled = true
    }

    private fun manga(id: String, title: String) = Manga(id, title, null, "", null, null, "ko", emptyList(), emptyList())
    private fun chapters(source: String, vararg numbers: String) =
        numbers.map { Chapter("$source-$it", source, it, null, null, "es", listOf("g"), 4, null) }

    private suspend fun enqueue(source: String, title: String, vararg numbers: String, auto: Boolean = false) =
        downloads.enqueue(manga(source, title), chapters(source, *numbers), auto)

    private suspend fun progress(): BatchProgress? = BatchProgress.of(
        db.downloadDao().all(), downloads.batch.members(), downloads.batch.paused,
        online = connected, unmetered = connected && wifi, wifiOnly = true, retrying = downloads.retrying,
    )

    private suspend fun show(n: DownloadNotices = notices) = DownloadNotifier.render(context, progress(), n, downloads.batch)

    private suspend fun runQueue() = downloads.processQueue(wifiOnly = true) { false }

    private fun active() = shadowOf(manager).activeNotifications.toList()
    private fun progressNotice() = active().firstOrNull { it.id == DownloadNotifier.PROGRESS_ID }
    private fun summaryNotice() = active().firstOrNull { it.id == DownloadNotifier.SUMMARY_ID }
    private fun text(n: android.service.notification.StatusBarNotification?) =
        n?.notification?.extras?.let { "${it.getCharSequence("android.title")} | ${it.getCharSequence("android.text")}" }

    // 2. Cola de un solo capítulo.
    @Test fun singleChapterShowsProgressThenSummary() = runBlocking {
        enqueue("md-a", "El Mago", "1")
        show()
        assertTrue(text(progressNotice()), text(progressNotice())!!.contains("El Mago · 0 de 1 capítulo · 0 %"))
        runQueue()
        show()
        assertNull("no queda un aviso de progreso viejo", progressNotice())
        assertTrue(text(summaryNotice()), text(summaryNotice())!!.contains("1 capítulo descargado"))
        // El resumen no se repite.
        manager.cancel(DownloadNotifier.SUMMARY_ID)
        show()
        assertNull(summaryNotice())
    }

    // 5. Contador del lote: «37 de 200 capítulos · 18,5 %».
    @Test fun counterOfTheBatch() {
        val rows = (1..200).map { row("c$it", "w1", "El Mago Infinito", if (it <= 37) DownloadState.DONE else DownloadState.QUEUED) }
        val p = BatchProgress.of(rows, rows.map { it.chapterId }.toSet(), paused = false, online = true, unmetered = true, wifiOnly = true)!!
        assertEquals("37 de 200 capítulos · 18,5 %", p.countLine)
        assertEquals(185, p.bar)
        // Lo descargado antes del lote no cuenta.
        val before = rows + row("old", "w1", "El Mago Infinito", DownloadState.DONE)
        assertEquals(200, BatchProgress.of(before, rows.map { it.chapterId }.toSet(), false, true, true, true)!!.total)
    }

    // 3 y 4. Varias obras: un solo aviso con el resumen.
    @Test fun severalWorksInOneNotice() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2")
        enqueue("md-b", "Obra B", "1")
        enqueue("md-c", "Obra C", "1")
        show()
        val shown = progressNotice()!!
        assertTrue(text(shown), text(shown)!!.contains("3 obras · 0 de 4 capítulos"))
        assertEquals(1, active().count { it.id == DownloadNotifier.PROGRESS_ID })
        val lines = shown.notification.extras.getCharSequenceArray("android.textLines")!!.map { it.toString() }
        assertTrue(lines.toString(), lines.contains("Obra A: 0 de 2"))
    }

    // 6, 7 y 8. Sin duplicados, identificador fijo y actualizaciones silenciosas.
    @Test fun oneSilentNoticeWithAFixedId() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2", "3")
        repeat(5) { show() }
        downloads.processQueue(true) { runBlocking { db.downloadDao().all() }.count { it.downloadState == DownloadState.DONE } >= 1 }
        show()
        assertEquals(1, active().size)
        val n = progressNotice()!!.notification
        assertTrue(n.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
        val channel = manager.getNotificationChannel(DownloadNotifier.CHANNEL_PROGRESS)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        // Los canales son propios, no el de capítulos nuevos.
        val ours = listOf(DownloadNotifier.CHANNEL_PROGRESS, DownloadNotifier.CHANNEL_FINISHED, DownloadNotifier.CHANNEL_FINISHED_SOUND, DownloadNotifier.CHANNEL_ERRORS)
        assertFalse(com.mangamanhwa.app.data.update.PublicationNotifier.CHANNEL_ID in ours)
    }

    // 9 y 10. Lo añadido durante la descarga se suma al mismo lote.
    @Test fun addingDuringTheDownloadGrowsTheSameBatch() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2")
        onFetch = { url ->
            if (url.contains("md-a-1/0")) runBlocking { enqueue("md-a", "Obra A", "3") }
        }
        downloads.processQueue(true) { runBlocking { db.downloadDao().all() }.count { it.downloadState == DownloadState.DONE } >= 1 }
        val p = progress()!!
        assertEquals(3, p.total)
        assertEquals(1, p.done)
        // Un lote nuevo solo empieza cuando el anterior terminó.
        onFetch = {}
        runQueue()
        enqueue("md-b", "Obra B", "1")
        assertEquals(1, progress()!!.total)
    }

    // 11. Pausa y reanudación (también lo que se añade en pausa).
    @Test fun pauseAndResume() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2")
        downloads.pauseAll()
        assertFalse(runQueue())
        assertTrue(db.downloadDao().all().all { it.downloadState == DownloadState.PAUSED_USER })
        enqueue("md-a", "Obra A", "3")
        assertEquals(DownloadState.PAUSED_USER, db.downloadDao().get("md-a-3")!!.downloadState)
        assertEquals(BatchState.PAUSED, progress()!!.state)
        show()
        val actions = progressNotice()!!.notification.actions.map { it.title.toString() }
        assertEquals(listOf("Reanudar", "Cancelar"), actions)
        assertTrue(fetched.isEmpty())
        downloads.resumeAll()
        runQueue()
        assertTrue(db.downloadDao().all().all { it.downloadState == DownloadState.DONE })
    }

    // 11 y 22. Pausar a mitad de un capítulo: no queda nada a medias y al reanudar se completa íntegro.
    @Test fun pauseMidChapterLeavesNothingHalfDone() = runBlocking {
        enqueue("md-a", "Obra A", "1")
        onFetch = { url -> if (url.endsWith("/1.jpg")) runBlocking { downloads.pauseAll() } }
        runQueue()
        val row = db.downloadDao().get("md-a-1")!!
        assertEquals(DownloadState.PAUSED_USER, row.downloadState)
        assertFalse(downloads.fileFor(row).exists())
        assertFalse(java.io.File(downloads.fileFor(row).path + ".part").exists())
        onFetch = {}
        downloads.resumeAll()
        runQueue()
        val done = db.downloadDao().get("md-a-1")!!
        assertEquals(DownloadState.DONE, done.downloadState)
        ZipFile(downloads.fileFor(done)).use { zip -> assertEquals(4, zip.size()) }
    }

    // 12 y 13. Cancelar: se quitan los pendientes del lote, se conservan los completos y no se vuelven a bajar solos.
    @Test fun cancelKeepsWhatIsDone() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2", "3", auto = true)
        downloads.processQueue(true) { runBlocking { db.downloadDao().all() }.count { it.downloadState == DownloadState.DONE } >= 1 }
        enqueue("md-b", "Otra", "1") // Mismo lote: también se cancela (es lo que dice el aviso).
        assertEquals(3, downloads.cancelBatch())
        val left = db.downloadDao().all()
        assertEquals(listOf("md-a-1"), left.map { it.chapterId })
        assertEquals(DownloadState.DONE, left.single().downloadState)
        // La automática no los vuelve a bajar (quedan excluidos, como cualquier capítulo quitado a mano).
        val excluded = db.autoDownloadDao().allExclusions().map { it.chapterId }.toSet()
        assertTrue(excluded.toString(), excluded.containsAll(listOf("md-a-2", "md-a-3")))
        assertEquals(BatchState.FINISHED, progress()!!.state)
        assertEquals(3, progress()!!.cancelled)
        assertFalse(downloads.batch.paused)
    }

    // 14 y 15. Sin conexión y sin Wi-Fi (automáticas con «solo Wi-Fi»).
    @Test fun waitingForTheNetwork() = runBlocking {
        enqueue("md-a", "Obra A", "1", auto = true)
        wifi = false
        runQueue()
        assertEquals(BatchState.WAITING_WIFI, progress()!!.state)
        connected = false
        assertEquals(BatchState.WAITING_NETWORK, progress()!!.state)
        show()
        assertTrue(text(progressNotice()), text(progressNotice())!!.startsWith("Esperando conexión"))
        // Esperando no es «en curso»: se puede apartar.
        assertFalse(progressNotice()!!.isOngoing)
    }

    // 16. Falta de espacio.
    @Test fun notEnoughSpace() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2")
        free = 0
        runQueue()
        assertEquals(BatchState.NO_SPACE, progress()!!.state)
    }

    // 17. Errores parciales: resumen con errores, en su canal.
    @Test fun partialErrors() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2")
        downloads.pagesOf = { id -> if (id == "md-a-2") throw java.io.IOException("La fuente no responde") else List(4) { "https://img.test/$id/$it.jpg" } }
        runQueue()
        val p = progress()!!
        assertEquals(BatchState.FINISHED_WITH_ERRORS, p.state)
        assertEquals("1 de 2 descargados · 1 con error", p.summaryLine)
        show()
        assertEquals(DownloadNotifier.CHANNEL_ERRORS, summaryNotice()!!.notification.channelId)
    }

    // 18 y 19. Reinicio: el lote y la pausa se conservan.
    @Test fun restartKeepsBatchAndPause() = runBlocking {
        enqueue("md-a", "Obra A", "1", "2")
        downloads.pauseAll()
        val again = newManager()
        assertEquals(setOf("md-a-1", "md-a-2"), again.batch.members())
        assertTrue(again.batch.paused)
        assertTrue(DownloadBatch(context).paused)
    }

    // 20. Sin permiso de notificaciones: no se avisa, pero se descarga igual.
    @Test fun deniedPermissionStillDownloads() = runBlocking {
        shadowOf(context).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        enqueue("md-a", "Obra A", "1")
        show()
        assertTrue(active().isEmpty())
        runQueue()
        assertEquals(DownloadState.DONE, db.downloadDao().get("md-a-1")!!.downloadState)
        show()
        assertTrue(active().isEmpty())
    }

    // 13 (ajustes). Sin progreso, el resumen llega igual; sonido desactivado por defecto.
    @Test fun settingsChangeWhatIsShown() = runBlocking {
        assertFalse(DownloadNotices().sound)
        enqueue("md-a", "Obra A", "1")
        show(DownloadNotices(progress = false))
        assertNull(progressNotice())
        runQueue()
        show(DownloadNotices(progress = false))
        assertEquals(DownloadNotifier.CHANNEL_FINISHED, summaryNotice()!!.notification.channelId)
        assertNull(manager.getNotificationChannel(DownloadNotifier.CHANNEL_FINISHED).sound)
        // Con sonido, el canal con sonido; sin «avisar al terminar», nada.
        manager.cancelAll()
        enqueue("md-a", "Obra A", "2")
        runQueue()
        show(DownloadNotices(sound = true))
        assertEquals(DownloadNotifier.CHANNEL_FINISHED_SOUND, summaryNotice()!!.notification.channelId)
        manager.cancelAll()
        enqueue("md-a", "Obra A", "3")
        runQueue()
        show(DownloadNotices(finished = false))
        assertNull(summaryNotice())
    }

    // 21 y 26. Preferencias propias (no dependen de los avisos de capítulos nuevos) y en las copias.
    @Test fun preferencesAreIndependentAndBackedUp() = runBlocking {
        val settings = SettingsRepository(context)
        settings.setNotifyNewChapters(false)
        assertEquals(DownloadNotices(), settings.current().downloadNotices)
        settings.setDownloadNotifyProgress(false)
        settings.setDownloadNotifySound(true)
        val exported = settings.exportAll()
        assertEquals("false", exported["download_notify_progress"].toString())
        assertEquals("true", exported["download_notify_sound"].toString())
        settings.setDownloadNotifyProgress(true)
        settings.setDownloadNotifySound(false)
        settings.importAll(exported)
        assertEquals(DownloadNotices(progress = false, sound = true), settings.current().downloadNotices)
        assertFalse(settings.current().notifyNewChapters)
    }

    // Tocar el aviso abre Descargas; las acciones cambian la cola real.
    @Test fun actionsAndTapTarget() = runBlocking {
        enqueue("md-a", "Obra A", "1")
        show()
        val n = progressNotice()!!.notification
        assertEquals(listOf("Pausar", "Cancelar"), n.actions.map { it.title.toString() })
        val tap = shadowOf(n.contentIntent).savedIntent
        assertTrue(tap.getBooleanExtra(DownloadNotifier.EXTRA_OPEN_DOWNLOADS, false))
        val pause = shadowOf(n.actions[0].actionIntent).savedIntent
        com.mangamanhwa.app.data.download.DownloadActionReceiver().onReceive(context, pause)
        // El receptor trabaja en segundo plano: se espera a que la cola quede en pausa.
        val until = System.currentTimeMillis() + 5_000
        while (!DownloadBatch(context).paused && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue(DownloadBatch(context).paused)
    }

    // 9. Cantidades desconocidas: mientras la fuente no dice cuántas páginas tiene el capítulo, no se
    // inventan («Preparando» y el capítulo sin «a de b páginas»); el porcentaje es de capítulos, no de bytes.
    @Test fun unknownQuantitiesAreNotInvented() {
        val members = setOf("c1", "c2", "c3")
        val waiting = listOf(row("c1", "w", "Obra", DownloadState.QUEUED), row("c2", "w", "Obra", DownloadState.QUEUED), row("c3", "w", "Obra", DownloadState.QUEUED))
        val preparing = BatchProgress.of(waiting, members, paused = false, online = true, unmetered = true, wifiOnly = false)!!
        assertEquals(com.mangamanhwa.app.data.download.BatchState.PREPARING, preparing.state)
        assertEquals("0 de 3 capítulos · 0 %", preparing.countLine)
        assertNull(preparing.currentLine)
        val started = BatchProgress.of(
            listOf(row("c1", "w", "Obra", DownloadState.RUNNING)) + waiting.drop(1), members,
            paused = false, online = true, unmetered = true, wifiOnly = false,
        )!!
        assertEquals("Ahora: Cap. 1", started.currentLine)
        val known = BatchProgress.of(
            listOf(row("c1", "w", "Obra", DownloadState.RUNNING).copy(pagesDone = 4, pageCount = 12)) + waiting.drop(1), members,
            paused = false, online = true, unmetered = true, wifiOnly = false,
        )!!
        assertEquals("Ahora: Cap. 1 (4 de 12 páginas)", known.currentLine)
        assertEquals("0 %", known.percentText)
    }

    private fun row(id: String, work: String, title: String, state: DownloadState) = DownloadEntity(
        chapterId = id, mangaId = work, mangaTitle = title, coverUrl = null, originalLanguage = null,
        chapterNumber = id.removePrefix("c"), chapterVolume = null, chapterTitle = null, language = "es", groups = "g",
        publishedAt = null, state = state.name, createdAt = 0,
    )

    private companion object {
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
    }
}
