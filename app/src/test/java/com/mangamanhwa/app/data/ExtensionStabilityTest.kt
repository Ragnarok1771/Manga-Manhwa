package com.mangamanhwa.app.data

import com.mangamanhwa.app.CrashReporter
import com.mangamanhwa.app.data.extensions.ExtHealthRecord
import com.mangamanhwa.app.data.extensions.ExtIdentity
import com.mangamanhwa.app.data.extensions.ExtOp
import com.mangamanhwa.app.data.extensions.ExtState
import com.mangamanhwa.app.data.extensions.ExtensionCatalog
import com.mangamanhwa.app.data.extensions.ExtensionHealth
import com.mangamanhwa.app.data.extensions.ExtensionManager
import com.mangamanhwa.app.data.extensions.ExtensionRepoClient
import com.mangamanhwa.app.data.extensions.InstalledExtension
import com.mangamanhwa.app.data.extensions.SafeMode
import com.mangamanhwa.app.data.extensions.attributeOwner
import eu.kanade.tachiyomi.network.interceptor.UncaughtExceptionInterceptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Etapa A de la auditoría v1.0.51: una extensión que no encaja con Shiori (LinkageError y familia) no
 * cierra la app, queda anotada con su motivo y se desactiva sola solo si es una incompatibilidad real;
 * los fallos temporales no la desactivan; el modo seguro arranca sin ejecutar extensiones.
 */
@RunWith(RobolectricTestRunner::class)
class ExtensionStabilityTest {
    private val context = RuntimeEnvironment.getApplication()
    private var clock = 1_000_000L
    private lateinit var file: File

    private val ext = ExtIdentity("eu.kanade.tachiyomi.extension.all.prueba", "Prueba", "1.4.2", 42)

    private fun health(version: String = "1.0.52") =
        ExtensionHealth(file, version, now = { clock }, writer = { it.run() })

    @Before fun setUp() {
        file = File(context.filesDir, "estado-prueba.json").also { it.delete() }
        SafeMode.now = { clock }
        SafeMode.init(context)
        SafeMode.exit()
    }

    @After fun tearDown() {
        file.delete()
        SafeMode.exit()
        SafeMode.now = System::currentTimeMillis
    }

    // ---- Clasificación ----

    @Test fun linkageFamilyIsBinaryIncompatibility() {
        val errors = listOf(
            LinkageError("x"),
            NoClassDefFoundError("x1"),
            VerifyError("overrides final method"),
            IncompatibleClassChangeError("x"),
            AbstractMethodError("x"),
            NoSuchMethodError("x"),
            NoSuchFieldError("x"),
            ExceptionInInitializerError(RuntimeException("init")),
            UnsatisfiedLinkError("libquickjs"),
            IOException("envuelto", NoClassDefFoundError("p2")),
            artMissingClass(),
        )
        for (e in errors) assertEquals(e.toString(), ExtState.BINARY, ExtensionHealth.classify(ExtOp.SEARCH, e))
    }

    /** Como lo lanza Android (visto en el emulador): ClassNotFoundException con el LinkageError suprimido. */
    private fun artMissingClass() = ClassNotFoundException("Didn't find class \"shiori.sonda.CargaRota\"").apply {
        addSuppressed(NoClassDefFoundError("Failed resolution of: Lshiori/sonda/ausente/Ausente;"))
    }

    @Test fun androidStyleMissingClassIsContained() {
        val e = guardedError(catalog()) { artMissingClass() }
        assertTrue(e is IOException)
        assertTrue(e.message!!.contains("no es compatible"))
        assertNotNull(com.mangamanhwa.app.data.extensions.linkageErrorIn(e))
        // Una clase que simplemente no existe (sin LinkageError) no es una incompatibilidad.
        assertEquals(ExtState.INIT, ExtensionHealth.classify(ExtOp.INIT, ClassNotFoundException("x")))
    }

    @Test fun otherFailuresAreNotBinary() {
        assertEquals(ExtState.INIT, ExtensionHealth.classify(ExtOp.INIT, IllegalStateException("x")))
        assertEquals(ExtState.TIMEOUT, ExtensionHealth.classify(ExtOp.SEARCH, InterruptedIOException("timeout")))
        assertEquals(ExtState.CONNECTION, ExtensionHealth.classify(ExtOp.SEARCH, UnknownHostException("web.invalid")))
        assertEquals(ExtState.CONNECTION, ExtensionHealth.classify(ExtOp.CHAPTERS, IOException("HTTP error 503")))
        assertEquals(ExtState.CONNECTION, ExtensionHealth.classify(ExtOp.DETAILS, IOException("HTTP error 429")))
        assertEquals(ExtState.SEARCH_ERROR, ExtensionHealth.classify(ExtOp.SEARCH, NoSuchElementException("x")))
        assertEquals(ExtState.SEARCH_ERROR, ExtensionHealth.classify(ExtOp.BROWSE, IOException("HTTP error 404")))
        assertEquals(ExtState.CHAPTERS_ERROR, ExtensionHealth.classify(ExtOp.CHAPTERS, NullPointerException()))
        assertEquals(ExtState.SOURCE_ERROR, ExtensionHealth.classify(ExtOp.PAGES, NullPointerException()))
    }

    // ---- Estado por extensión ----

    @Test fun binaryIncompatibilityBlocksOnlyThatVersion() {
        val h = health()
        val r = h.failure(ext, 7L, ExtOp.SEARCH, NoClassDefFoundError("p2"))
        assertTrue(r.blocked)
        assertEquals(ExtState.BINARY, r.state)
        assertTrue(h.isBlocked(ext.pkg, ext.versionCode))

        // Una versión nueva de la extensión se vuelve a comprobar (puede estar arreglada).
        h.reevaluate(ext.copy(versionCode = 43, versionName = "1.4.3"))
        assertFalse(h.isBlocked(ext.pkg))
        assertEquals(ExtState.UNCHECKED, h.record(ext.pkg)!!.state)
        assertTrue(h.record(ext.pkg)!!.note!!.contains("versión de la extensión"))
    }

    @Test fun newShioriVersionRechecksBlockedExtension() {
        health("1.0.52").failure(ext, 7L, ExtOp.CHAPTERS, AbstractMethodError("x"))
        val h = health("1.0.53")
        assertFalse(h.isBlocked(ext.pkg, ext.versionCode))
        h.reevaluate(ext)
        assertFalse(h.isBlocked(ext.pkg))
        assertTrue(h.record(ext.pkg)!!.note!!.contains("versión de Shiori"))
    }

    @Test fun timeoutsSuspendButNeverBlock() {
        val h = health()
        repeat(ExtensionHealth.SUSPEND_AFTER - 1) {
            val r = h.timeout(ext, 7L, ExtOp.SEARCH, 12_000)
            assertEquals(ExtState.TIMEOUT, r.state)
            assertFalse(h.isSuspended(ext.pkg))
        }
        val r = h.timeout(ext, 7L, ExtOp.SEARCH, 12_000)
        assertEquals(ExtState.SUSPENDED, r.state)
        assertFalse(r.blocked)
        assertTrue(h.isSuspended(ext.pkg))
        assertFalse(h.isBlocked(ext.pkg))

        // La suspensión es temporal.
        clock += ExtensionHealth.SUSPEND_MS + 1
        assertFalse(h.isSuspended(ext.pkg))
        // Y una respuesta correcta la deja operativa.
        h.success(ext, 7L)
        assertEquals(ExtState.OK, h.record(ext.pkg)!!.state)
        assertEquals(0, h.record(ext.pkg)!!.failures)
    }

    @Test fun connectionFailuresNeverBlock() {
        val h = health()
        repeat(10) { h.failure(ext, 7L, ExtOp.SEARCH, UnknownHostException("web.invalid")) }
        assertFalse(h.isBlocked(ext.pkg))
        assertEquals(ExtState.SUSPENDED, h.record(ext.pkg)!!.state)
    }

    @Test fun userRecheckClearsBlockAndSuspension() {
        val h = health()
        h.failure(ext, 7L, ExtOp.SEARCH, VerifyError("x"))
        h.recheck(ext.pkg)
        assertFalse(h.isBlocked(ext.pkg))
        assertEquals(ExtState.UNCHECKED, h.record(ext.pkg)!!.state)
    }

    @Test fun stateSurvivesRestart() {
        health().failure(ext, 7L, ExtOp.SEARCH, NoClassDefFoundError("p2"))
        val again = health()
        val r = again.record(ext.pkg)!!
        assertTrue(r.blocked)
        assertEquals("1.4.2", r.versionName)
        assertEquals(42L, r.versionCode)
        assertEquals("1.0.52", r.shioriVersion)
        assertEquals(7L, r.sourceId)
        assertEquals(ExtOp.SEARCH, r.operation)
        assertTrue(r.trace!!.contains("NoClassDefFoundError"))
    }

    @Test fun corruptStateFileIsIgnored() {
        file.writeText("{no es json")
        assertTrue(health().records.value.isEmpty())
    }

    @Test fun reportHasNoPersonalData() {
        val h = health()
        val e = IOException(
            "GET https://web.example/buscar?q=secreto&user=yo falló; Cookie: cf_clearance=abc123; " +
                "Authorization: Bearer tok123; contacto persona@example.com",
        )
        h.failure(ext, 7L, ExtOp.SEARCH, e)
        val report = h.report(ext.pkg, listOf(7L))
        for (secret in listOf("q=secreto", "abc123", "tok123", "persona@example.com", "user=yo")) {
            assertFalse("Se coló «$secret»", report.contains(secret))
        }
        assertTrue(report.contains("Prueba (${ext.pkg})"))
        assertTrue(report.contains("1.4.2 (42)"))
        assertTrue(report.contains("Shiori 1.0.52"))
        assertTrue(report.contains("fuente 7"))
        assertTrue(report.contains("https://web.example/buscar?…"))
    }

    @Test fun displayedState() {
        fun installed(enabled: Boolean = true, error: String? = null) = InstalledExtension(
            pkg = ext.pkg, name = ext.name, versionCode = ext.versionCode, versionName = ext.versionName,
            iconUrl = null, sources = emptyList(), enabled = enabled, error = error,
        )
        val blocked = ExtHealthRecord(pkg = ext.pkg, state = ExtState.BINARY, blocked = true)
        assertEquals(ExtState.UNCHECKED, ExtensionHealth.display(installed(), null, false))
        assertEquals(ExtState.USER_DISABLED, ExtensionHealth.display(installed(enabled = false), blocked, false))
        assertEquals(ExtState.BINARY, ExtensionHealth.display(installed(), blocked, false))
        assertEquals(ExtState.SAFE_MODE, ExtensionHealth.display(installed(error = "En pausa (modo seguro)"), null, true))
        val expired = ExtHealthRecord(pkg = ext.pkg, state = ExtState.SUSPENDED, suspendedUntil = 10)
        assertEquals(ExtState.TIMEOUT, ExtensionHealth.display(installed(), expired, false, now = 20))
    }

    // ---- Contención en las llamadas a las extensiones ----

    private fun catalog(): ExtensionCatalog {
        val client = OkHttpClient()
        val manager = ExtensionManager(context, ExtensionRepoClient(client, Json), client).also { it.start() }
        runBlocking { withTimeout(20_000) { manager.ready.first { it } } }
        return ExtensionCatalog(manager)
    }

    private fun guardedError(catalog: ExtensionCatalog, op: ExtOp = ExtOp.SEARCH, error: () -> Throwable): Throwable =
        runBlocking {
            try {
                catalog.guarded(-1L, op, "La búsqueda") { throw error() }
                fail("No falló")
                error("inalcanzable")
            } catch (e: Throwable) {
                e
            }
        }

    @Test fun guardedTurnsLinkageErrorsIntoIoErrors() {
        val catalog = catalog()
        val cases = listOf<() -> Throwable>(
            { NoClassDefFoundError("x1") },
            { ExceptionInInitializerError(IllegalStateException("static")) },
            { IncompatibleClassChangeError("x") },
            { AbstractMethodError("x") },
            { UnsatisfiedLinkError("libquickjs.so") },
            { VerifyError("overrides final method") },
            { RuntimeException("envuelto", NoSuchMethodError("x")) },
        )
        for (case in cases) {
            val e = guardedError(catalog, error = case)
            assertTrue(e.toString(), e is IOException)
            assertTrue(e.message!!.contains("no es compatible"))
            assertTrue(generateSequence(e) { it.cause }.any { it is LinkageError })
        }
    }

    @Test fun guardedKeepsCancellation() {
        val e = guardedError(catalog()) { CancellationException("cancelada") }
        assertTrue(e is CancellationException)
    }

    @Test fun guardedConvertsStackOverflowAndRecoverableOom() {
        val catalog = catalog()
        assertTrue(guardedError(catalog) { StackOverflowError() } is IOException)
        catalog.heapHasRoom = { true }
        assertTrue(guardedError(catalog) { OutOfMemoryError("respuesta") } is IOException)
        // Sin memoria de verdad no se finge que se puede seguir.
        catalog.heapHasRoom = { false }
        assertTrue(guardedError(catalog) { OutOfMemoryError("sin memoria") } is OutOfMemoryError)
    }

    @Test fun guardedLeavesOtherVmErrorsAlone() {
        assertTrue(guardedError(catalog()) { InternalError("vm") } is InternalError)
    }

    @Test fun guardedGivesFriendlyMessageForOrdinaryFailures() {
        val e = guardedError(catalog()) { NoSuchElementException("No element of the collection") }
        assertTrue(e is IOException)
        assertFalse(e.message!!.contains("no es compatible"))
    }

    // ---- Una incompatibilidad real de la máquina virtual ----

    /** Como en la v1.0.51: una clase de la extensión sobrescribe un método que en Shiori es final. */
    @Test fun realOverrideOfFinalMethodIsContained() {
        // Control: con el método sin sellar la "extensión" funciona.
        val ok = TwoClassLoader(parent(finalMethod = false), child())
        val value = ok.loadClass("sh.Child").getDeclaredConstructor().newInstance().let {
            it.javaClass.getMethod("m").invoke(it)
        }
        assertEquals(2, value)

        val broken = TwoClassLoader(parent(finalMethod = true), child())
        val catalog = catalog()
        val e = guardedError(catalog) { runCatching { broken.loadClass("sh.Child") }.exceptionOrNull()!! }
        assertTrue(e is IOException)
        val linkage = generateSequence(e) { it.cause }.first { it is LinkageError }
        assertTrue(linkage.message.orEmpty(), linkage.message.orEmpty().contains("final"))
        // Y el estado la deja desactivada por incompatibilidad.
        val r = health().failure(ext, 7L, ExtOp.SEARCH, linkage)
        assertTrue(r.blocked)
    }

    /** Como la prueba 2a de la sonda: la extensión usa una clase que no existe en Shiori. */
    @Test fun realMissingClassIsContained() {
        val loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String, resolve: Boolean): Class<*> = synchronized(this) {
                when (name) {
                    "shiori.sonda.ausente.Ausente" -> throw ClassNotFoundException(name)
                    "shiori.sonda.CargaRota" -> findLoadedClass(name) ?: run {
                        val bytes = parent.getResourceAsStream("shiori/sonda/CargaRota.class")!!.readBytes()
                        defineClass(name, bytes, 0, bytes.size)
                    }
                    else -> super.loadClass(name, resolve)
                }
            }
        }
        val e = guardedError(catalog()) {
            runCatching { Class.forName("shiori.sonda.CargaRota", true, loader).getDeclaredConstructor().newInstance() }
                .exceptionOrNull()!!
        }
        assertTrue(e is IOException)
        assertTrue(generateSequence(e) { it.cause }.any { it is NoClassDefFoundError })
    }

    // ---- OkHttp: el error no sale del hilo de la red ----

    private fun brokenClient() = OkHttpClient.Builder()
        .addInterceptor(UncaughtExceptionInterceptor())
        .addInterceptor { throw NoClassDefFoundError("x1") }
        .build()

    @Test fun interceptorLinkageErrorFailsTheCallOnly() {
        val request = Request.Builder().url("http://127.0.0.1:9/").build()
        try {
            brokenClient().newCall(request).execute()
            fail("No falló")
        } catch (e: IOException) {
            assertTrue(e.cause is NoClassDefFoundError)
        }
    }

    @Test fun asyncInterceptorLinkageErrorDoesNotKillTheThread() {
        val uncaught = AtomicReference<Throwable?>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.set(e) }
        try {
            val failure = AtomicReference<IOException?>()
            val done = CountDownLatch(1)
            brokenClient().newCall(Request.Builder().url("http://127.0.0.1:9/").build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { failure.set(e); done.countDown() }
                override fun onResponse(call: Call, response: Response) { response.close(); done.countDown() }
            })
            assertTrue(done.await(15, TimeUnit.SECONDS))
            assertTrue(failure.get()?.cause is NoClassDefFoundError)
            Thread.sleep(200)
            assertNull(uncaught.get())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    // ---- A quién se atribuye un error ----

    @Test fun ownerFromExtensionPathInMessage() {
        val pkg = "eu.kanade.tachiyomi.extension.all.mangamillion"
        val e = LinkageError(
            "Method java.lang.Object p2.decodeSerializableValue(...) overrides final method in class " +
                "kotlinx.serialization.encoding.AbstractDecoder (declaration of 'p2' appears in " +
                "/data/user/0/com.mangamanhwa.app/files/exts/$pkg.ext)",
        )
        assertEquals(pkg, attributeOwner(e, setOf(pkg, "otra"), { true }, emptyMap()))
        // Una ruta de una extensión que no está instalada no se atribuye.
        assertNull(attributeOwner(e, setOf("otra"), { true }, emptyMap()))
    }

    @Test fun ownerFromObfuscatedClassesLoadedOnlyByOneExtension() {
        val e = RuntimeException("x").apply {
            stackTrace = arrayOf(
                StackTraceElement("x1", "n", null, 1),
                StackTraceElement("okhttp3.internal.http.RealInterceptorChain", "proceed", null, 1),
                StackTraceElement("p2", "a", null, 1),
            )
        }
        val app: (String) -> Boolean = { it.startsWith("okhttp3.") }
        val a: (String) -> Boolean = { it == "x1" || it == "p2" }
        val b: (String) -> Boolean = { it == "x1" }
        assertEquals("a", attributeOwner(e, setOf("a", "b"), app, mapOf("a" to a, "b" to b)))
        // Si dos pueden ser la dueña, no se acusa a ninguna.
        assertNull(attributeOwner(e, setOf("a", "b"), app, mapOf("a" to a, "b" to a)))
        // Una extensión ya desinstalada (su cargador sigue en memoria) no es la dueña.
        assertNull(attributeOwner(e, setOf("b"), app, mapOf("a" to a, "b" to b)))
    }

    @Test fun ownerFromPackagePrefix() {
        val e = RuntimeException("x").apply {
            stackTrace = arrayOf(StackTraceElement("eu.kanade.tachiyomi.extension.es.web.Web", "parse", null, 1))
        }
        assertEquals("eu.kanade.tachiyomi.extension.es.web", attributeOwner(e, setOf("eu.kanade.tachiyomi.extension.es.web"), { false }, emptyMap()))
    }

    @Test fun appErrorsHaveNoOwner() {
        val e = IllegalStateException("x").apply {
            stackTrace = arrayOf(
                StackTraceElement("com.mangamanhwa.app.ui.MainActivity", "onCreate", null, 1),
                StackTraceElement("android.app.Activity", "performCreate", null, 1),
            )
        }
        assertNull(attributeOwner(e, setOf("a"), { false }, mapOf("a" to { _: String -> true })))
    }

    @Test fun onlySomeErrorsAreContainable() {
        assertTrue(CrashReporter.containable(RuntimeException()))
        assertTrue(CrashReporter.containable(NoClassDefFoundError()))
        assertTrue(CrashReporter.containable(ExceptionInInitializerError()))
        assertTrue(CrashReporter.containable(StackOverflowError()))
        assertFalse(CrashReporter.containable(OutOfMemoryError()))
        assertFalse(CrashReporter.containable(InternalError()))
    }

    // ---- Modo seguro ----

    @Test fun safeModeAfterThreeCrashesInWindow() {
        SafeMode.crashed(60_000, "a"); clock += 60_000
        SafeMode.crashed(60_000, "b"); clock += 60_000
        assertFalse(SafeMode.evaluateAtStart())
        SafeMode.crashed(60_000, "a"); clock += 1_000
        assertTrue(SafeMode.evaluateAtStart())
        assertTrue(SafeMode.isPaused("a"))
        assertEquals(listOf("a", "b"), SafeMode.suspects)
        assertNotNull(SafeMode.reason)
    }

    @Test fun safeModeAfterTwoCrashesRightAtStart() {
        SafeMode.crashed(5_000, null); clock += 10_000
        SafeMode.crashed(4_000, null); clock += 1_000
        assertTrue(SafeMode.evaluateAtStart())
    }

    @Test fun oldOrLateCrashesDoNotStartSafeMode() {
        com.mangamanhwa.app.CrashReporter.clear(context)
        SafeMode.crashed(600_000, null); clock += SafeMode.WINDOW_MS + 1
        SafeMode.crashed(600_000, null); clock += 1_000
        SafeMode.crashed(600_000, null); clock += 1_000
        // M3 §4: falló una vez en la suite completa de M2 sin dejar traza. Si vuelve a fallar, el informe dice
        // qué cierres había anotados y, si un hilo lanzó una excepción no capturada mientras tanto, cuál.
        val recorded = context.getSharedPreferences("modo_seguro", android.content.Context.MODE_PRIVATE).getString("cierres", null)
        val active = SafeMode.evaluateAtStart()
        assertFalse(
            "Modo seguro activado. Cierres anotados: $recorded (reloj de la prueba: $clock). Motivo: ${SafeMode.reason}. " +
                "Último cierre registrado: ${com.mangamanhwa.app.CrashReporter.pending(context)}",
            active,
        )
    }

    @Test fun safeModeAllowsSingleExtensionsAndExits() {
        repeat(3) { SafeMode.crashed(60_000, null); clock += 1_000 }
        assertTrue(SafeMode.evaluateAtStart())
        SafeMode.allow("a")
        assertFalse(SafeMode.isPaused("a"))
        assertTrue(SafeMode.isPaused("b"))
        // Sobrevive a reiniciar la app.
        SafeMode.init(context)
        assertTrue(SafeMode.active.value)
        assertFalse(SafeMode.isPaused("a"))
        SafeMode.exit()
        assertFalse(SafeMode.isPaused("b"))
        SafeMode.init(context)
        assertFalse(SafeMode.active.value)
    }

    // ---- La sonda, contra las bibliotecas sin reducir ----

    @Test fun probeRunsCleanOnTheJvm() {
        val result = shiori.sonda.Sonda.ejecutar(context)
        val lines = result.lines().filter { it.isNotBlank() }
        assertEquals(result, 11, lines.size)
        assertTrue(result, lines.none { it.startsWith("FALLO") })
        // QuickJS es nativo: en el ordenador no hay biblioteca .so y debe decirlo como aviso.
        assertTrue(result, lines.last().startsWith("AVISO") || lines.last().startsWith("OK"))
    }

    // ---- Clases hechas a mano (como las de una extensión compilada contra otra versión) ----

    private class TwoClassLoader(private val parentBytes: ByteArray, private val childBytes: ByteArray) :
        ClassLoader(null) {
        override fun findClass(name: String): Class<*> = when (name) {
            "sh.Parent" -> defineClass(name, parentBytes, 0, parentBytes.size)
            "sh.Child" -> defineClass(name, childBytes, 0, childBytes.size)
            else -> throw ClassNotFoundException(name)
        }
    }

    private fun parent(finalMethod: Boolean) = classFile("sh/Parent", "java/lang/Object", if (finalMethod) 0x0011 else 0x0001, 4)
    private fun child() = classFile("sh/Child", "sh/Parent", 0x0001, 5)

    /** Una clase pública con constructor vacío y `int m()` que devuelve una constante (iconst_[n - 3]). */
    private fun classFile(name: String, superName: String, methodAccess: Int, iconst: Int): ByteArray {
        val pool = ByteArrayOutputStream()
        val p = DataOutputStream(pool)
        var count = 1
        fun utf8(s: String): Int { p.writeByte(1); p.writeUTF(s); return count++ }
        fun klass(n: String): Int { val u = utf8(n); p.writeByte(7); p.writeShort(u); return count++ }
        val thisClass = klass(name)
        val superClass = klass(superName)
        val init = utf8("<init>")
        val voidDesc = utf8("()V")
        p.writeByte(12); p.writeShort(init); p.writeShort(voidDesc); val nat = count++
        p.writeByte(10); p.writeShort(superClass); p.writeShort(nat); val superInit = count++
        val m = utf8("m")
        val intDesc = utf8("()I")
        val code = utf8("Code")

        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(0xCAFEBABE.toInt()); writeShort(0); writeShort(52)
            writeShort(count); write(pool.toByteArray())
            writeShort(0x0021); writeShort(thisClass); writeShort(superClass)
            writeShort(0); writeShort(0)
            writeShort(2)
            fun method(access: Int, nameIdx: Int, desc: Int, bytecode: ByteArray) {
                writeShort(access); writeShort(nameIdx); writeShort(desc); writeShort(1)
                writeShort(code); writeInt(12 + bytecode.size)
                writeShort(1); writeShort(1); writeInt(bytecode.size); write(bytecode)
                writeShort(0); writeShort(0)
            }
            method(0x0001, init, voidDesc, byteArrayOf(0x2a, 0xb7.toByte(), (superInit shr 8).toByte(), superInit.toByte(), 0xb1.toByte()))
            method(methodAccess, m, intDesc, byteArrayOf(iconst.toByte(), 0xac.toByte()))
            writeShort(0)
        }
        return out.toByteArray()
    }
}
