package com.mangamanhwa.app.ui.reader

import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mangamanhwa.app.data.DoublePage
import com.mangamanhwa.app.data.PageFit
import com.mangamanhwa.app.data.ReaderMode
import com.mangamanhwa.app.data.ReaderOption
import com.mangamanhwa.app.data.ReaderOrientation
import com.mangamanhwa.app.data.ReaderPrefLayers
import com.mangamanhwa.app.data.ReaderPrefs
import com.mangamanhwa.app.data.ReaderScope
import com.mangamanhwa.app.data.SystemBars
import kotlinx.coroutines.delay

/** Textos de la tarjeta del final de capítulo (M2 §10-§11), sin Android (para las pruebas). */
object ChapterEnd {
    private val FINISHED = setOf("completed", "completado", "finalizado", "terminado")

    /** La obra consta como finalizada en su fuente. */
    fun finished(status: String?) = status?.trim()?.lowercase() in FINISHED

    /**
     * Qué decir cuando no hay capítulo siguiente. Se distingue «no hay más en esta fuente por ahora» (la
     * obra sigue publicándose o no se sabe) de «la obra está terminada». Nunca se dice que hay más.
     */
    fun noNext(status: String?): String =
        if (finished(status)) {
            "La obra está finalizada: este es el último capítulo disponible en esta fuente."
        } else {
            "Estás al día: no hay más capítulos en esta fuente por ahora."
        }

    /** Estado de lectura del capítulo abierto. Cargar la última imagen no marca nada. */
    fun readStatus(read: Boolean, offerReason: String?): String = when {
        read -> "Leído"
        offerReason != null -> "$offerReason Aún no consta como leído."
        else -> "Aún no consta como leído."
    }
}

/**
 * Tarjeta del final del capítulo (M2 §10-§11): va después de la última página (en vertical, tras la
 * última imagen; en páginas, una página más). No tapa la última página ni cambia de capítulo sola.
 */
@Composable
internal fun ChapterEndCard(
    state: ReaderState,
    availability: suspend () -> String?,
    onMark: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val next = state.next
    var nextState by remember(next?.id) { mutableStateOf<String?>(null) }
    // El estado real del siguiente (descargado, imágenes precargadas…), mientras se ve la tarjeta.
    LaunchedEffect(next?.id) {
        if (next == null) return@LaunchedEffect
        while (true) {
            nextState = runCatching { availability() }.getOrNull()
            delay(AVAILABILITY_EVERY_MS)
        }
    }
    val offer = state.endOffer?.takeIf { it.chapterId == state.chapter?.id && !it.ask }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp)
            .background(Color(0xFF1C1B1F), RoundedCornerShape(16.dp))
            .padding(20.dp)
            .testTag("fin-capitulo"),
    ) {
        Text("Fin del capítulo", color = Color.White, style = MaterialTheme.typography.titleMedium)
        state.chapter?.displayName?.let { Text(it, color = Color.LightGray, textAlign = TextAlign.Center) }
        if (state.chapterRead) {
            Text("✓ ${ChapterEnd.readStatus(true, null)}", color = MaterialTheme.colorScheme.primary)
        } else {
            Text(ChapterEnd.readStatus(false, offer?.reason), color = Color.LightGray, textAlign = TextAlign.Center)
            OutlinedButton(onClick = onMark) { Text("Marcar como leído") }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.15f), modifier = Modifier.padding(vertical = 4.dp))
        if (next != null) {
            Text("Siguiente: ${next.displayName}", color = Color.White, textAlign = TextAlign.Center)
            nextState?.let { Text(it, color = Color.LightGray, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
            Button(onClick = onNext) { Text("Siguiente capítulo") }
        } else {
            Text(ChapterEnd.noNext(state.workStatus), color = Color.White, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            if (state.previous != null) TextButton(onClick = onPrevious) { Text("Capítulo anterior") }
            TextButton(onClick = onBack) { Text("Volver a la ficha") }
        }
    }
}

/**
 * Orientación y brillo del lector (M2 §15, §17): solo la ventana de Shiori mientras el lector está
 * abierto; al salir vuelve todo como estaba. Nunca cambia el ajuste de rotación ni el brillo del móvil.
 */
@Composable
internal fun ReaderWindowEffects(orientation: ReaderOrientation, brightness: Float?) {
    val activity = LocalActivity.current ?: return
    val original = remember { activity.requestedOrientation }
    DisposableEffect(orientation) {
        activity.requestedOrientation = when (orientation) {
            ReaderOrientation.AUTO -> original
            ReaderOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ReaderOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose { activity.requestedOrientation = original }
    }
    DisposableEffect(brightness) {
        val window = activity.window
        window.attributes = window.attributes.also {
            it.screenBrightness = brightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        onDispose {
            window.attributes = window.attributes.also { it.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}

/**
 * Ajustes del lector (M2 §22): cada cambio se guarda para esta obra, para todas o solo mientras el
 * lector está abierto. Se dice de dónde sale cada valor y se puede volver al siguiente nivel.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ReaderSettingsSheet(
    layers: ReaderPrefLayers,
    autoReason: String?,
    onSet: (ReaderOption, String?, ReaderScope) -> Unit,
    onPreviewBrightness: (Float?) -> Unit,
    onDismiss: () -> Unit,
    /**
     * Desde Ajustes (fuera del lector): solo los valores generales y sin el modo, que Ajustes ya muestra
     * aparte con su lista (es la misma preferencia, no un duplicado).
     */
    generalOnly: Boolean = false,
) {
    var scope by remember { mutableStateOf(if (generalOnly) ReaderScope.GENERAL else ReaderScope.WORK) }
    val prefs = layers.effective
    ModalBottomSheet(
        onDismissRequest = { onPreviewBrightness(null); onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .testTag("ajustes-lector"),
        ) {
            Text(if (generalOnly) "Ajustes generales del lector" else "Ajustes del lector", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            if (generalOnly) {
                Text(
                    "Para todas las obras. Lo elegido para una obra concreta (desde el lector) va por delante.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text("Guardar los cambios para:", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderScope.entries.forEach { s ->
                        FilterChip(selected = scope == s, onClick = { scope = s }, label = { Text(s.label) })
                    }
                }
            }
            if (scope == ReaderScope.WORK) {
                Text(
                    "El brillo y la pantalla completa son del móvil, no de la obra: se guardan para todas.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            fun <T : Enum<T>> section(option: ReaderOption, entries: List<T>, label: (T) -> String, current: T) = Triple(option, entries.map { it.name to label(it) }, current.name)

            val sections = listOfNotNull(
                section(ReaderOption.MODE, ReaderMode.entries, { it.label }, prefs.mode).takeUnless { generalOnly },
                section(ReaderOption.DOUBLE_PAGE, DoublePage.entries, { it.label }, prefs.doublePage),
                section(ReaderOption.FIT, PageFit.entries, { it.label }, prefs.fit),
                section(ReaderOption.ORIENTATION, ReaderOrientation.entries, { it.label }, prefs.orientation),
                section(ReaderOption.SYSTEM_BARS, SystemBars.entries, { it.label }, prefs.systemBars),
            )
            sections.forEach { (option, choices, current) ->
                OptionHeader(option, layers, scope, onSet)
                if (option == ReaderOption.MODE && prefs.mode == ReaderMode.AUTO && autoReason != null) {
                    Text("Automático usa: $autoReason.", style = MaterialTheme.typography.bodySmall)
                }
                if (option == ReaderOption.DOUBLE_PAGE || option == ReaderOption.FIT) {
                    Text("Solo en los modos de páginas.", style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.forEach { (name, label) ->
                        FilterChip(selected = name == current, onClick = { onSet(option, name, scope) }, label = { Text(label) })
                    }
                }
            }

            OptionHeader(ReaderOption.BRIGHTNESS, layers, scope, onSet)
            val system = prefs.brightness == null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Usar el brillo del sistema", modifier = Modifier.weight(1f))
                Switch(
                    checked = system,
                    onCheckedChange = { on ->
                        onSet(ReaderOption.BRIGHTNESS, if (on) ReaderPrefs.SYSTEM_BRIGHTNESS else brightnessText(DEFAULT_BRIGHTNESS), scope)
                    },
                )
            }
            if (!system) {
                var dragging by remember { mutableStateOf<Float?>(null) }
                Slider(
                    value = dragging ?: prefs.brightness ?: DEFAULT_BRIGHTNESS,
                    onValueChange = { dragging = it; onPreviewBrightness(it) },
                    onValueChangeFinished = {
                        dragging?.let { onSet(ReaderOption.BRIGHTNESS, brightnessText(it), scope) }
                        dragging = null
                        onPreviewBrightness(null)
                    },
                    valueRange = ReaderPrefs.MIN_BRIGHTNESS..1f,
                    modifier = Modifier.testTag("brillo"),
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Título de una opción con de dónde sale su valor y cómo quitarlo del nivel elegido. */
@Composable
private fun OptionHeader(option: ReaderOption, layers: ReaderPrefLayers, scope: ReaderScope, onSet: (ReaderOption, String?, ReaderScope) -> Unit) {
    val target = if (scope == ReaderScope.WORK && !option.perWork) ReaderScope.GENERAL else scope
    val from = when (layers.scopeOf(option)) {
        ReaderScope.SESSION -> "solo ahora"
        ReaderScope.WORK -> "de esta obra"
        ReaderScope.GENERAL -> "general"
        null -> "por defecto"
    }
    val has = when (target) {
        ReaderScope.SESSION -> option in layers.session
        ReaderScope.WORK -> option in layers.work
        ReaderScope.GENERAL -> option in layers.general
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(option.label, style = MaterialTheme.typography.titleSmall)
            Text("Ahora: $from", style = MaterialTheme.typography.bodySmall)
        }
        if (has) {
            TextButton(onClick = { onSet(option, null, target) }) {
                Text(
                    when (target) {
                        ReaderScope.SESSION -> "Quitar el de ahora"
                        ReaderScope.WORK -> "Usar el general"
                        ReaderScope.GENERAL -> "Valor por defecto"
                    },
                )
            }
        }
    }
}

internal fun brightnessText(value: Float): String =
    String.format(java.util.Locale.ROOT, "%.2f", value.coerceIn(ReaderPrefs.MIN_BRIGHTNESS, 1f))

private const val DEFAULT_BRIGHTNESS = 0.5f

/** Cada cuánto se mira de nuevo si el siguiente capítulo ya está preparado. */
private const val AVAILABILITY_EVERY_MS = 2_000L

/** Ajuste de una página a la pantalla (M2 §16): sin deformarla ni bajar su resolución. */
object PageFits {
    fun scale(fit: PageFit): androidx.compose.ui.layout.ContentScale = when (fit) {
        PageFit.SCREEN -> androidx.compose.ui.layout.ContentScale.Fit
        PageFit.WIDTH -> androidx.compose.ui.layout.ContentScale.FillWidth
        PageFit.HEIGHT -> androidx.compose.ui.layout.ContentScale.FillHeight
        PageFit.ORIGINAL -> androidx.compose.ui.layout.ContentScale.None
    }

    /** Ajustada al ancho se empieza por arriba (como se lee); el resto, centrada. */
    fun alignment(fit: PageFit): Alignment = if (fit == PageFit.WIDTH) Alignment.TopCenter else Alignment.Center
}
