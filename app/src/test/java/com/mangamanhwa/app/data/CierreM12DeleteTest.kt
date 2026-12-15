package com.mangamanhwa.app.data

import androidx.room.Room
import com.mangamanhwa.app.data.backup.ShioriBackup
import com.mangamanhwa.app.data.download.AutoDownloadMode
import com.mangamanhwa.app.data.download.AutoDownloadPlan
import com.mangamanhwa.app.data.download.AutoDownloads
import com.mangamanhwa.app.data.download.DownloadManager
import com.mangamanhwa.app.data.download.DownloadState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.local.AppDatabase
import com.mangamanhwa.app.data.local.ChapterProgressEntity
import com.mangamanhwa.app.data.local.LibraryEntity
import com.mangamanhwa.app.data.remote.MangaDexApi
import com.mangamanhwa.app.data.update.PublicationLog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Cierre de M1.2 §16 — pruebas de aceptación 1-19: borrar descargas (un capítulo, una obra, todas),
 * desactivar o conservar la descarga automática, reactivarla recuperando o no lo borrado, vista previa
 * igual a lo que se hace, y concurrencia. Fuente simulada (sin peticiones reales) y la cola de verdad.
 */
@RunWith(RobolectricTestRunner::class)
class CierreM12DeleteTest {
    private val context = RuntimeEnvironment.getApplication()
    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var db: AppDatabase
    private lateinit var repository: MangaRepository
    private lateinit var downloads: DownloadManager
    private lateinit var auto: AutoDownloads
    private lateinit var settings: SettingsRepository
    private lateinit var extensions: ExtensionManager

    /** Capítulos de cada obra de la fuente simulada: (número, título, grupo). */
    private val feeds = HashMap<String, List<Triple<String, String?, String>>>()
    private var requests = 0

    /** Estado simulado del móvil. */
    private var connected = true
    private var wifi = true
    private var free = 10L * 1024 * 1024 * 1024
    /** Páginas que se han «bajado» (para ver que no se gastan datos donde no toca). */
    /** Páginas pedidas; las descargas van en paralelo, así que la lista es sincronizada. */
    private val fetched: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        requests++
        val url = chain.request().url
        val id = url.pathSegments.getOrNull(1).orEmpty()
        val items = feeds[id].orEmpty().joinToString(",") { (n, title, group) ->
            val t = title?.let { ""","title":"$it"""" } ?: ""
            val key = "$n-${title.orEmpty().filter(Char::isLetterOrDigit)}-$group"
            """{"id":"$id-$key","attributes":{"chapter":"$n"$t,"translatedLanguage":"es","pages":3,"readableAt":"2030-01-01T10:00:00+00:00"},""" +
                """"relationships":[{"id":"grp-$group","type":"scanlation_group","attributes":{"name":"$group"}}]}"""
        }
        val body = if (url.pathSegments.lastOrNull() == "feed") """{"data":[$items],"total":${feeds[id].orEmpty().size}}""" else "{}"
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    @Before fun setUp() = runBlocking {
        // WorkManager sin ejecutar nada: aquí la cola se procesa a mano (processQueue).
        runCatching {
            androidx.work.WorkManager.initialize(context, androidx.work.Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, json), client).also { it.start() }
        withTimeout(20_000) { manager.ready.first { it } }
        extensions = manager
        downloads = DownloadManager(context, db).apply {
            pagesOf = { id -> List(3) { "https://img.test/$id/$it.jpg" } }
            bytesOf = { url -> fetched += url; TestImages.jpeg(url) }
            cachedOf = { null } // Sin la caché de imágenes del proceso (la de otras pruebas).
            wifiOnlyOf = { settings.current().autoDownloadWifiOnly }
            unmetered = { connected && wifi }
            online = { connected }
            freeSpace = { free }
        }
        repository = MangaRepository(MangaDexApi(client, json), db, ExtensionCatalog(manager), downloads = downloads)
        settings = SettingsRepository(context).apply {
            setAutoDownloadMode(AutoDownloadMode.PENDING)
            setAutoDownloadWifiOnly(true)
            setAutoDownloadsAwaitConfirm(false)
            setNotifyNewChapters(true)
        }
        auto = newAuto()
    }

    /** Como en MangaApp: la revisión de la biblioteca avisa a la descarga automática. */
    private fun newAuto() = AutoDownloads(
        context, db, downloads, settings,
        chaptersOf = { repository.chapters(it) },
        mangaOf = { workId, source ->
            db.libraryDao().get(workId)?.let { Manga(source, it.title, null, "", null, null, "ko", emptyList(), emptyList()) }
                ?: Manga(source, "Obra", null, "", null, null, "ko", emptyList(), emptyList())
        },
        isOnline = { connected },
    ).also { a ->
        repository.autoDownloads = a
        repository.onChaptersChecked = { workId, chapters -> a.reconcile(workId, chapters) }
    }

    @After fun tearDown() = db.close()

    private fun feed(vararg numbers: String, group: String = "g") = numbers.map { Triple(it, null as String?, group) }

    private suspend fun work(source: String, title: String, vararg numbers: String, inLibrary: Boolean = true): String {
        val workId = repository.works.ensure(source, title)
        feeds[source] = feed(*numbers)
        if (inLibrary) {
            db.libraryDao().upsert(LibraryEntity(workId, title, null, "ko", ReadingStatus.READING.name, 1, 1, sourceId = source))
            repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) // punto de partida
        }
        return workId
    }

    private suspend fun rows(workId: String) = db.downloadDao().forManga(workId).sortedBy { it.chapterNumber?.toDoubleOrNull() }

    private suspend fun numbers(workId: String, state: DownloadState? = null) =
        rows(workId).filter { state == null || it.downloadState == state }.map { it.chapterNumber }

    /** Lo que haría el trabajo de descargas en segundo plano. */
    private suspend fun runQueue() = downloads.processQueue(settings.current().autoDownloadWifiOnly) { false }

    private suspend fun read(workId: String, vararg numbers: String) {
        val all = repository.chapters(db.libraryDao().get(workId)?.sourceId ?: error("sin fuente"))
        repository.setChaptersRead(all.filter { it.number in numbers }, read = true)
    }


    private fun mangaOf(source: String) = Manga(source, "Obra", null, "", null, null, "ko", emptyList(), emptyList())

    private suspend fun ids(workId: String) = rows(workId).map { it.chapterId }

    /** Lo que hace «Borrar todo» en la ficha o en Descargas para una obra. */
    private suspend fun deleteWork(workId: String, disable: Boolean) = downloads.deleteWork(workId, ids(workId), disable)

    /** Activa (sin recuperar nada) y baja lo que toque. */
    private suspend fun enabledAndDownloaded(workId: String) {
        auto.enable(workId, null)
        runQueue()
    }

    // 1. Un capítulo borrado de una obra con descarga automática: queda excluido y la obra sigue activada.
    @Test fun t01_deletingOneChapterKeepsTheSubscription() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        enabledAndDownloaded(a)
        val second = rows(a).first { it.chapterNumber == "2" }
        downloads.delete(listOf(second.chapterId))
        assertTrue("borrar un capítulo nunca desactiva", auto.isEnabled(a))
        assertEquals(1, auto.excludedCount(a))
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        auto.reconcileAll()
        assertEquals(listOf("1", "3"), numbers(a))
    }

    // 2. Borrar todo + desactivar: nada vuelve a la cola, ni lo publicado después.
    @Test fun t02_deleteAllAndDisable() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        enabledAndDownloaded(a)
        val files = rows(a).map { downloads.fileFor(it) }
        val result = deleteWork(a, disable = true)
        assertEquals(3, result.chapters)
        assertEquals(1, result.disabledAuto)
        assertFalse(auto.isEnabled(a))
        assertTrue(rows(a).isEmpty())
        assertTrue(files.none { it.exists() })
        feeds["md-a"] = feed("1", "2", "3", "4")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        auto.reconcileAll()
        assertTrue(rows(a).isEmpty())
    }

    // 3. Borrar todo + conservar: lo borrado no vuelve; lo que se publique después, sí.
    @Test fun t03_deleteAllAndKeep() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        enabledAndDownloaded(a)
        val result = deleteWork(a, disable = false)
        assertEquals(0, result.disabledAuto)
        assertTrue(auto.isEnabled(a))
        assertEquals(3, auto.excludedCount(a))
        auto.reconcileAll()
        assertTrue(rows(a).isEmpty())
        feeds["md-a"] = feed("1", "2", "3", "4")
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertEquals(listOf("4"), numbers(a))
    }

    // 4. Reactivar con exclusiones antiguas: la vista previa las cuenta aparte y ofrece recuperarlas.
    @Test fun t04_reactivatingWithOldExclusions() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        enabledAndDownloaded(a)
        deleteWork(a, disable = true)
        val list = repository.chapters("md-a")
        val keep = auto.preview(a, list, AutoDownloadMode.PENDING, recoverDeleted = false)
        assertEquals(3, keep.deleted)
        assertEquals(0, keep.count)
        val recover = auto.preview(a, list, AutoDownloadMode.PENDING, recoverDeleted = true)
        assertEquals(0, recover.deleted)
        assertEquals(3, recover.recovered)
        assertEquals(3, recover.count)
    }

    // 5. Reactivar recuperando: se quitan solo las exclusiones de esta obra y se pone en cola.
    @Test fun t05_reactivatingAndRecovering() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        val b = work("md-b", "B", "1", "2")
        enabledAndDownloaded(a)
        enabledAndDownloaded(b)
        deleteWork(a, disable = true)
        downloads.delete(listOf(rows(b).first().chapterId)) // B: un capítulo excluido
        assertEquals(3, auto.enable(a, null, recoverDeleted = true))
        assertEquals(0, auto.excludedCount(a))
        assertEquals(listOf("1", "2", "3"), numbers(a))
        assertEquals("las de otra obra no se tocan", 1, auto.excludedCount(b))
    }

    // 6. Reactivar conservando las exclusiones: lo borrado sigue fuera.
    @Test fun t06_reactivatingAndKeepingExclusions() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        enabledAndDownloaded(a)
        downloads.delete(rows(a).filter { it.chapterNumber != "3" }.map { it.chapterId })
        auto.disable(a)
        assertEquals(0, auto.enable(a, null, recoverDeleted = false))
        assertEquals(2, auto.excludedCount(a))
        assertEquals(listOf("3"), numbers(a))
    }

    // 7. Obra completa: también lo leído (salvo lo borrado si no se recupera).
    @Test fun t07_wholeWork() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3", "4")
        read(a, "1", "2")
        val list = repository.chapters("md-a")
        val p = auto.preview(a, list, AutoDownloadMode.WHOLE)
        assertEquals(0, p.read)
        assertEquals(4, p.count)
        assertEquals(4, auto.enable(a, null, mode = AutoDownloadMode.WHOLE))
        assertEquals(AutoDownloadMode.WHOLE, auto.modeOf(a))
        assertEquals("la general no cambia", AutoDownloadMode.PENDING, auto.generalMode())
    }

    // 8. Capítulos pendientes: lo leído no, y se cuenta aparte.
    @Test fun t08_pendingChapters() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3", "4")
        read(a, "1", "2")
        val p = auto.preview(a, repository.chapters("md-a"), AutoDownloadMode.PENDING)
        assertEquals(2, p.read)
        assertEquals(2, p.count)
        assertEquals(2, auto.enable(a, null))
        assertEquals(listOf("3", "4"), numbers(a))
    }

    // 9. La vista previa coincide con lo que se pone en cola, en cada combinación.
    @Test fun t09_previewEqualsWhatIsQueued() = runBlocking {
        for (mode in AutoDownloadMode.entries) for (recover in listOf(false, true)) {
            db.clearAllTables()
            val a = work("md-a", "A", "1", "2", "3", "4", "5")
            enabledAndDownloaded(a)
            downloads.delete(rows(a).filter { it.chapterNumber in setOf("1", "4") }.map { it.chapterId })
            auto.disable(a)
            read(a, "1", "2")
            val list = repository.chapters("md-a")
            val preview = auto.previews(a, list)[mode to recover]!!
            assertEquals(preview, auto.preview(a, list, mode, recover))
            val queued = auto.enable(a, "md-a", list, mode = mode, recoverDeleted = recover)
            assertEquals("$mode recuperar=$recover", preview.count, queued)
            assertEquals(preview.toQueue.map { it.id }.toSet(), rows(a).filter { it.downloadState == DownloadState.QUEUED }.map { it.chapterId }.toSet())
        }
    }

    // 10. Un capítulo con varias condiciones (leído, borrado y descargado...) se cuenta una sola vez.
    @Test fun t10_severalConditionsAreCountedOnce() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3", "4", "5")
        enabledAndDownloaded(a)
        downloads.delete(rows(a).filter { it.chapterNumber in setOf("1", "2") }.map { it.chapterId })
        read(a, "1", "3")
        feeds["md-a"] = feed("1", "2", "3", "4", "5", "6")
        val list = repository.chapters("md-a", refresh = true)
        for (mode in AutoDownloadMode.entries) for (recover in listOf(false, true)) {
            val p = auto.preview(a, list, mode, recover)
            assertEquals("$mode $recover", p.story, p.downloaded + p.queued + p.read + p.deleted + p.count)
        }
        val pending = auto.preview(a, list, AutoDownloadMode.PENDING, recoverDeleted = false)
        assertEquals(3, pending.downloaded) // 3, 4 y 5 (el 3 leído, pero descargado: cuenta como descargado)
        assertEquals(1, pending.read) // el 1 (leído y borrado: leído)
        assertEquals(1, pending.deleted) // el 2
        assertEquals(1, pending.count) // el 6
        assertEquals(listOf("6"), pending.toQueue.map { it.number })
    }

    // 11. Borrar todas las descargas de Shiori: resumen, exclusiones y desactivar las automáticas afectadas.
    @Test fun t11_deleteAllOfShiori() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        val b = work("md-b", "B", "1")
        enabledAndDownloaded(a)
        downloads.enqueue(mangaOf("md-b"), repository.chapters("md-b"))
        runQueue()
        val summary = downloads.deleteAllSummary()
        assertEquals(3, summary.downloaded)
        assertEquals(2, summary.works)
        assertEquals(1, summary.autoWorks)
        val result = downloads.deleteAll(disableAuto = true)
        assertEquals(3, result.chapters)
        assertEquals(1, result.disabledAuto)
        assertFalse(auto.isEnabled(a))
        assertTrue(db.downloadDao().all().isEmpty())
        assertTrue(java.io.File(context.filesDir, "downloads").listFiles().orEmpty().isEmpty())
        assertEquals(2, auto.excludedCount(a))
        assertEquals(0, auto.excludedCount(b)) // B no tenía automática: nada que excluir
    }

    // 12. Las demás suscripciones no cambian (borrar todo de una obra, o todo lo de Shiori).
    @Test fun t12_otherSubscriptionsAreUntouched() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        val b = work("md-b", "B", "1", "2")
        val c = work("md-c", "C") // aún sin capítulos: activada, sin nada descargado ni en cola
        enabledAndDownloaded(a)
        enabledAndDownloaded(b)
        auto.enable(c, null, mode = AutoDownloadMode.WHOLE)
        deleteWork(a, disable = true)
        assertTrue(auto.isEnabled(b))
        assertEquals(listOf("1", "2"), numbers(b, DownloadState.DONE))
        // Todo lo de Shiori: solo se desactivan las obras con algo descargado o en cola.
        assertTrue(rows(c).isEmpty())
        assertEquals(1, downloads.deleteAllSummary().autoWorks)
        downloads.deleteAll(disableAuto = true)
        assertFalse("B tenía descargas: se desactiva", auto.isEnabled(b))
        assertTrue("C no tenía nada: no cambia", auto.isEnabled(c))
        assertEquals(AutoDownloadMode.WHOLE, auto.modeOf(c))
    }

    // 13. Una descarga en curso que se borra no deja archivo ni vuelve a escribir su fila.
    @Test fun t13_cancellingARunningDownload() = runBlocking {
        val a = work("md-a", "A", "1")
        auto.enable(a, null)
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        downloads.bytesOf = { url ->
            fetched += url
            started.countDown()
            release.await(10, java.util.concurrent.TimeUnit.SECONDS)
            TestImages.jpeg(url)
        }
        val row = rows(a).single()
        val worker = launch(kotlinx.coroutines.Dispatchers.IO) { runQueue() }
        assertTrue(started.await(10, java.util.concurrent.TimeUnit.SECONDS))
        val result = deleteWork(a, disable = true)
        release.countDown()
        worker.join()
        assertEquals(0, result.chapters - 1) // la fila en curso se cuenta como borrada
        assertTrue(rows(a).isEmpty())
        assertFalse(downloads.fileFor(row).exists())
        assertFalse(java.io.File(downloads.fileFor(row).path + ".part").exists())
        assertFalse(auto.isEnabled(a))
    }

    // 14. Revisión y borrado a la vez: lo borrado nunca vuelve a la cola.
    @Test fun t14_concurrentReconcileAndDelete() = runBlocking {
        val a = work("md-a", "A", *(1..60).map { "$it" }.toTypedArray())
        auto.enable(a, null)
        val list = repository.chapters("md-a")
        repeat(10) {
            val deleting = async(kotlinx.coroutines.Dispatchers.Default) { deleteWork(a, disable = false) }
            val checks = (1..4).map { async(kotlinx.coroutines.Dispatchers.Default) { auto.reconcile(a, list) } }
            deleting.await()
            checks.forEach { it.await() }
            assertTrue("vuelta $it: ${numbers(a)}", rows(a).isEmpty())
        }
        assertEquals(60, auto.excludedCount(a))
        assertTrue(auto.isEnabled(a))
    }

    // 15. Un capítulo nuevo publicado mientras se borra: con la suscripción conservada se descarga; sin ella, no.
    @Test fun t15_newPublicationDuringDelete() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        enabledAndDownloaded(a)
        feeds["md-a"] = feed("1", "2", "3")
        val check = async(kotlinx.coroutines.Dispatchers.Default) { repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) }
        val del = async(kotlinx.coroutines.Dispatchers.Default) { downloads.deleteWork(a, rows(a).filter { it.chapterNumber != "3" }.map { it.chapterId }, false) }
        del.await(); check.await()
        auto.reconcileAll()
        assertEquals(listOf("3"), numbers(a))

        val b = work("md-b", "B", "1", "2")
        enabledAndDownloaded(b)
        feeds["md-b"] = feed("1", "2", "3")
        val check2 = async(kotlinx.coroutines.Dispatchers.Default) { repository.checkUpdates(via = PublicationLog.VIA_PERIODIC) }
        val del2 = async(kotlinx.coroutines.Dispatchers.Default) { deleteWork(b, disable = true) }
        del2.await(); check2.await()
        // Si la revisión puso el 3 en cola antes del borrado, el borrado lo quitó; después, nada lo añade.
        auto.reconcileAll()
        repository.checkUpdates(via = PublicationLog.VIA_PERIODIC)
        assertTrue(numbers(b).toString(), rows(b).isEmpty())
        assertFalse(auto.isEnabled(b))
    }

    // 16. Tras reiniciar, se mantiene lo decidido (exclusiones y suscripción).
    @Test fun t16_afterARestart() = runBlocking {
        val a = work("md-a", "A", "1", "2")
        enabledAndDownloaded(a)
        deleteWork(a, disable = false)
        downloads = DownloadManager(context, db).apply {
            pagesOf = downloads.pagesOf; bytesOf = downloads.bytesOf; cachedOf = downloads.cachedOf; wifiOnlyOf = downloads.wifiOnlyOf
            unmetered = downloads.unmetered; online = downloads.online; freeSpace = downloads.freeSpace
        }
        auto = newAuto()
        assertTrue(auto.isEnabled(a))
        assertEquals(0, auto.reconcileAll())
        assertTrue(rows(a).isEmpty())
        assertEquals(2, auto.excludedCount(a))
    }

    // 17. La copia de seguridad conserva exclusiones y modalidad propia; al restaurar no se baja nada sin confirmar.
    @Test fun t17_backupRestore() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null, mode = AutoDownloadMode.WHOLE)
        runQueue()
        downloads.delete(listOf(rows(a).first().chapterId))
        val backups = com.mangamanhwa.app.data.backup.BackupManager(context, db, settings, extensions)
        val copy = backups.decode(backups.encode(backups.build(full = true)))
        assertEquals(AutoDownloadMode.WHOLE.name, copy.autoDownloads.single().mode)
        assertEquals(1, copy.downloadExclusions.size)
        db.clearAllTables()
        backups.restoreData(copy)
        val restored = repository.works.workIdOf("md-a")!!
        assertEquals(1, auto.excludedCount(restored)) // restaurar no borra exclusiones
        assertEquals(AutoDownloadMode.WHOLE, auto.modeOf(restored))
        assertEquals(1, auto.pendingConfirmation())
        auto.reconcileAll()
        assertTrue("nada sin confirmar", rows(restored).isEmpty())
        auto.confirmRestored()
        assertEquals(listOf("2", "3"), numbers(restored))
    }

    // 18. Borrar descargas no toca el progreso, lo leído, la Biblioteca ni la identidad.
    @Test fun t18_progressAndLibraryArePreserved() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        enabledAndDownloaded(a)
        read(a, "1", "2")
        val progress = db.progressDao().completedFor(a).map { it.chapterId }.toSet()
        val library = db.libraryDao().get(a)
        val refs = repository.works.refs(a)
        deleteWork(a, disable = true)
        downloads.deleteAll(disableAuto = true)
        assertEquals(progress, db.progressDao().completedFor(a).map { it.chapterId }.toSet())
        assertEquals(library?.status, db.libraryDao().get(a)?.status)
        assertEquals(library?.sourceId, db.libraryDao().get(a)?.sourceId)
        assertEquals(refs, repository.works.refs(a))
        assertEquals(a, repository.works.workIdOf("md-a"))
    }

    // 19. Tras borrar, el lote y su aviso no cuentan lo que ya no existe; tras borrar todo, no queda aviso.
    @Test fun t19_notificationsAndCountersAfterDeleting() = runBlocking {
        val a = work("md-a", "A", "1", "2", "3")
        auto.enable(a, null)
        fun progress() = com.mangamanhwa.app.data.download.BatchProgress.of(
            kotlinx.coroutines.runBlocking { db.downloadDao().all() }, downloads.batch.members(),
            paused = false, online = true, unmetered = true, wifiOnly = true,
        )
        assertEquals(3, progress()!!.total)
        downloads.delete(listOf(rows(a).first().chapterId))
        assertEquals(2, progress()!!.total)
        assertEquals(1, progress()!!.cancelled)
        val nm = androidx.core.app.NotificationManagerCompat.from(context)
        val notice = androidx.core.app.NotificationCompat.Builder(context, "downloads").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("3 capítulos descargados").build()
        @Suppress("MissingPermission") nm.notify(com.mangamanhwa.app.data.download.DownloadNotifier.SUMMARY_ID, notice)
        downloads.pauseAll()
        downloads.deleteAll(disableAuto = true)
        assertFalse("sin pausa pendiente", downloads.batch.paused)
        val shadow = org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
        assertTrue(shadow.allNotifications.isEmpty())
        val after = progress()
        assertTrue(after == null || after.total == 0)
    }
}
