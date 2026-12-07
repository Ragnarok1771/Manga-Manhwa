package com.mangamanhwa.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Colores sueltos para elegir rápido sin usar la rueda. */
private val SWATCHES = listOf(
    0xFFFF5C8A, 0xFFF44336, 0xFFFF8A50, 0xFFFFB300, 0xFFFFD54F, 0xFFD4E157, 0xFF66BB6A, 0xFF26A69A,
    0xFF4FC3F7, 0xFF42A5F5, 0xFF5C6BC0, 0xFFB388FF, 0xFFAB47BC, 0xFFF06292, 0xFF8D6E63, 0xFF90A4AE,
    0xFFFFFFFF, 0xFFFAF7FA, 0xFF2A2830, 0xFF121216, 0xFF000000,
).map { Color(it) }

/**
 * Ventana para elegir un color: rueda (tono y saturación), barra de brillo, colores sueltos y
 * código hexadecimal. [onPick] recibe null para volver al color por defecto.
 */
@Composable
fun ColorPickerDialog(
    title: String,
    initial: Color,
    onDismiss: () -> Unit,
    onPick: (Color?) -> Unit,
) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var hue by remember { mutableFloatStateOf(hsv[0]) }
    var saturation by remember { mutableFloatStateOf(hsv[1]) }
    var value by remember { mutableFloatStateOf(hsv[2]) }
    val color = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value)))
    fun setColor(c: Color) {
        val out = FloatArray(3)
        android.graphics.Color.colorToHSV(c.toArgb(), out)
        // Para grises la rueda no tiene tono: se conserva el anterior.
        if (out[1] > 0f) hue = out[0]
        saturation = out[1]
        value = out[2]
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ColorWheel(
                    hue = hue,
                    saturation = saturation,
                    value = value,
                    onChange = { h, s ->
                        hue = h
                        saturation = s
                        // Si estaba casi negro, al tocar la rueda se ve el color.
                        if (value < 0.2f) value = 1f
                    },
                    modifier = Modifier.fillMaxWidth(0.85f).align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(8.dp))
                Text("Brillo", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SWATCHES) { swatch ->
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                .clickable { setColor(swatch) },
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(color)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            hexOf(color),
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                        )
                        Text(
                            "Toca la rueda o un color de arriba",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(color) }) { Text("Aplicar") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onPick(null) }) { Text("Por defecto") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

/** Rueda de color: el ángulo es el tono y la distancia al centro, la saturación. */
@Composable
fun ColorWheel(
    hue: Float,
    saturation: Float,
    value: Float,
    onChange: (hue: Float, saturation: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val callback by rememberUpdatedState(onChange)
    Canvas(
        modifier
            .aspectRatio(1f)
            .padding(4.dp)
            .pointerInput(Unit) {
                fun pick(position: Offset) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val radius = min(cx, cy)
                    val dx = position.x - cx
                    val dy = position.y - cy
                    val angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat().let { if (it < 0) it + 360f else it }
                    callback(angle, (hypot(dx, dy) / radius).coerceIn(0f, 1f))
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pick(down.position)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) break
                        pick(change.position)
                        change.consume()
                    }
                }
            },
    ) {
        val radius = size.minDimension / 2f
        val hues = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
        drawCircle(Brush.sweepGradient(hues, center), radius)
        drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, radius), radius)
        // Más oscuro según el brillo elegido.
        drawCircle(Color.Black.copy(alpha = 1f - value), radius)
        val rad = Math.toRadians(hue.toDouble())
        val point = Offset(
            center.x + (cos(rad) * saturation * radius).toFloat(),
            center.y + (sin(rad) * saturation * radius).toFloat(),
        )
        drawCircle(Color.Black.copy(alpha = 0.5f), 13.dp.toPx(), point, style = Stroke(4.dp.toPx()))
        drawCircle(Color.White, 11.dp.toPx(), point, style = Stroke(3.dp.toPx()))
    }
}

private fun hexOf(color: Color): String = "#%06X".format(color.toArgb() and 0xFFFFFF)
