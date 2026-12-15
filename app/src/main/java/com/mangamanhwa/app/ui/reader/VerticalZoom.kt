package com.mangamanhwa.app.ui.reader

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Zoom de la lectura vertical (M2 §16). Con dos dedos se amplía (hasta [MAX]) alrededor del punto pellizcado;
 * ampliada, un dedo mueve la vista por la página ampliada y lo que sobra en vertical desplaza la lista (con su
 * inercia). Sin zoom no hace nada: la lista se desplaza y responde a los toques igual que antes.
 *
 * Solo amplía lo que ya se dibuja: no vuelve a cargar ni a decodificar las páginas (mismas imágenes, misma
 * memoria). Las páginas se cargan a la resolución de la fuente con el ancho de la pantalla como máximo: una
 * imagen más estrecha que la pantalla (lo habitual en las tiras) se ve ampliada con todo su detalle; una más
 * ancha que la pantalla se ve con el detalle de ese ancho.
 */
@Stable
class VerticalZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offsetX by mutableFloatStateOf(0f)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set

    val zoomed: Boolean get() = scale > 1.01f

    fun reset() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
    }

    /**
     * Pellizco: [factor] de zoom alrededor de [centroid] y [pan] de los dos dedos. Lo que se pase del borde de
     * arriba o de abajo se devuelve (en píxeles de la lista) para desplazar la lista.
     */
    fun transform(factor: Float, pan: Offset, centroid: Offset, size: IntSize): Float {
        val old = scale
        val new = (old * factor).coerceIn(1f, MAX)
        if (new <= 1.001f) {
            reset()
            return 0f
        }
        // El punto bajo los dedos se queda donde está (con el origen arriba a la izquierda).
        offsetX = centroid.x - (centroid.x - offsetX) * new / old + pan.x
        val y = centroid.y - (centroid.y - offsetY) * new / old + pan.y
        scale = new
        offsetX = offsetX.coerceIn(minX(size), 0f)
        return moveY(y, size)
    }

    /** Un dedo con zoom: mueve la vista; lo que sobra en vertical se devuelve para desplazar la lista. */
    fun panBy(delta: Offset, size: IntSize): Float {
        offsetX = (offsetX + delta.x).coerceIn(minX(size), 0f)
        return moveY(offsetY + delta.y, size)
    }

    private fun moveY(target: Float, size: IntSize): Float {
        val clamped = target.coerceIn(-(scale - 1f) * size.height, 0f)
        val leftover = target - clamped
        offsetY = clamped
        // Dedo hacia arriba (leftover negativo): la lista avanza. En píxeles de la lista (sin zoom).
        return -leftover / scale
    }

    private fun minX(size: IntSize) = -(scale - 1f) * size.width

    companion object {
        const val MAX = 3f
    }
}

/**
 * Los gestos del zoom (ver [VerticalZoomState]) para la lista vertical [list]. Van en un contenedor de la
 * lista que no se amplía (sus coordenadas son siempre las de la pantalla); la lista lleva [verticalZoomLayer].
 * Cada vez que estos gestos desplazan la lista se llama a [onUserScroll]: lo mueve el usuario, como al
 * arrastrar (cuenta para lo leído igual que sin zoom).
 */
@Composable
fun Modifier.verticalZoom(zoom: VerticalZoomState, list: LazyListState, onUserScroll: () -> Unit = {}): Modifier {
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val userScroll = rememberUpdatedState(onUserScroll)
    // Un solo gestor por zoom y lista: si se creara otro en cada recomposición, Compose reiniciaría los gestos
    // (y uno en curso se perdería).
    val gestures: suspend PointerInputScope.() -> Unit = remember(zoom, list, scope, decay) {
        {
            // La inercia en curso (se para al volver a tocar).
            var fling: Job? = null
            fun scroll(spill: Float) {
                if (spill == 0f) return
                userScroll.value()
                list.dispatchRawDelta(spill)
            }
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                fling?.cancel()
                val slop = viewConfiguration.touchSlop
                var pinched = false
                var panning = false
                var travel = Offset.Zero
                val velocity = VelocityTracker()
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        // Dos dedos: zoom (la lista no se entera).
                        pinched = true
                        scroll(zoom.transform(event.calculateZoom(), event.calculatePan(), event.calculateCentroid(useCurrent = true), size))
                        event.changes.forEach { it.consume() }
                    } else if (pressed.size == 1 && zoom.zoomed && !pinched) {
                        val change = pressed.first()
                        val delta = change.positionChange()
                        if (!panning) {
                            travel += delta
                            if (travel.getDistance() > slop) panning = true
                        }
                        if (panning) {
                            velocity.addPosition(change.uptimeMillis, change.position)
                            scroll(zoom.panBy(delta, size))
                            change.consume()
                        }
                    } else if (pinched) {
                        // Al levantar uno de los dos dedos no se empieza a mover la vista de golpe.
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
                if (panning) {
                    val speed = velocity.calculateVelocity().y
                    if (kotlin.math.abs(speed) > 50f) {
                        fling = scope.launch {
                            var last = 0f
                            AnimationState(0f, speed).animateDecay(decay) {
                                val step = value - last
                                last = value
                                scroll(zoom.panBy(Offset(0f, step), size))
                            }
                        }
                    }
                }
            }
        }
    }
    return pointerInput(zoom, list, gestures)
}

/** Dibuja la lista ampliada según [zoom] (solo dibujo: no vuelve a cargar ni a medir las páginas). */
fun Modifier.verticalZoomLayer(zoom: VerticalZoomState): Modifier =
    graphicsLayer {
            scaleX = zoom.scale
            scaleY = zoom.scale
            translationX = zoom.offsetX
            translationY = zoom.offsetY
            transformOrigin = TransformOrigin(0f, 0f)
        }

/** Una página de la lista vertical a la vista: su posición y su alto, en píxeles de la lista. */
internal data class SeenItem(val index: Int, val offset: Int, val size: Int)

/**
 * Lo que se ve de la lista vertical: la primera página y la altura dentro de ella (en milésimas, en pasos del
 * 1 %), la última página visible y si se ve el final del capítulo (el borde inferior de la última página).
 */
internal data class SeenView(val first: Int, val offset: Int, val lastVisible: Int, val endVisible: Boolean)

/**
 * Calcula [SeenView]. Sin zoom, con toda la lista a la vista (igual que siempre). Con zoom ([scale] > 1),
 * con lo que se ve en la vista ampliada: así no se da por visto el final del capítulo (ni se guarda una
 * posición) que la vista ampliada no muestra, por ejemplo al estar ampliada la parte de arriba de la última
 * página. [items] son las páginas que la lista tiene a la vista; [tolerance], los píxeles de margen para el
 * final.
 */
internal fun seenView(
    items: List<SeenItem>,
    viewportStart: Int,
    viewportEnd: Int,
    firstIndex: Int,
    firstScroll: Int,
    lastIndex: Int,
    lastSettled: Boolean,
    scale: Float,
    offsetY: Float,
    tolerance: Int,
): SeenView {
    val zoomed = scale > 1.01f
    val pages = items.filter { it.index <= lastIndex }
    val first: Int
    val offset: Int
    val inView: List<SeenItem>
    val bottom: Float
    if (!zoomed) {
        first = firstIndex.coerceAtMost(lastIndex)
        val size = items.firstOrNull { it.index == first }?.size ?: 0
        offset = if (size > 0) (firstScroll * 100 / size).coerceIn(0, 99) * 10 else 0
        inView = pages
        bottom = viewportEnd.toFloat()
    } else {
        // La vista ampliada muestra de la lista desde top hasta bottom (sin zoom: de viewportStart a viewportEnd).
        val top = viewportStart - offsetY / scale
        bottom = top + (viewportEnd - viewportStart) / scale
        inView = pages.filter { it.offset < bottom && it.offset + it.size > top }
        val at = inView.firstOrNull { it.offset <= top && it.offset + it.size > top } ?: inView.firstOrNull()
        first = (at?.index ?: firstIndex).coerceAtMost(lastIndex)
        offset = if (at != null && at.size > 0) (((top - at.offset) * 100 / at.size).toInt()).coerceIn(0, 99) * 10 else 0
    }
    val lastVisible = inView.maxOfOrNull { it.index } ?: first
    val lastItem = inView.firstOrNull { it.index == lastIndex }
    val endVisible = lastItem != null && lastSettled && lastItem.offset + lastItem.size <= bottom + tolerance
    return SeenView(first, offset, lastVisible, endVisible)
}
