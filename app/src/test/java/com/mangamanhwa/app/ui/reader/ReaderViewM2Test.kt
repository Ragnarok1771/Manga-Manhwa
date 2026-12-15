package com.mangamanhwa.app.ui.reader

import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clipToBounds
import com.mangamanhwa.app.data.ReaderOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M2 §15-17 (pruebas de aceptación 8-11 de §23): orientación, zoom de la lectura vertical, brillo y pantalla
 * completa. Lo que cambia la ventana se deshace al salir del lector.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReaderViewM2Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun warmUp() = NativeGraphics.warmUp()

    private val activity get() = rule.activity

    // 8: la orientación elegida solo vale mientras el lector está abierto; al salir vuelve la de la app.
    @Test fun t08_orientationOnlyWhileReading() {
        val before = activity.requestedOrientation
        var reading by mutableStateOf(true)
        var orientation by mutableStateOf(ReaderOrientation.LANDSCAPE)
        rule.setContent { if (reading) ReaderWindowEffects(orientation, null) }
        rule.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, activity.requestedOrientation)
        orientation = ReaderOrientation.PORTRAIT
        rule.waitForIdle()
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, activity.requestedOrientation)
        // «Automática»: la del móvil (la que tenía la app), sin forzar nada.
        orientation = ReaderOrientation.AUTO
        rule.waitForIdle()
        assertEquals(before, activity.requestedOrientation)
        orientation = ReaderOrientation.LANDSCAPE
        rule.waitForIdle()
        reading = false
        rule.waitForIdle()
        assertEquals(before, activity.requestedOrientation)
    }

    // 10: el brillo propio solo en el lector; sin valor, el del sistema; al salir, el del sistema.
    @Test fun t10_brightnessOnlyWhileReading() {
        var reading by mutableStateOf(true)
        var brightness by mutableStateOf<Float?>(0.3f)
        rule.setContent { if (reading) ReaderWindowEffects(ReaderOrientation.AUTO, brightness) }
        rule.waitForIdle()
        assertEquals(0.3f, activity.window.attributes.screenBrightness, 0.001f)
        brightness = null
        rule.waitForIdle()
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE, activity.window.attributes.screenBrightness, 0.001f)
        brightness = 0.8f
        rule.waitForIdle()
        assertEquals(0.8f, activity.window.attributes.screenBrightness, 0.001f)
        reading = false
        rule.waitForIdle()
        assertEquals(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE, activity.window.attributes.screenBrightness, 0.001f)
    }

    // 11: pantalla completa: la pantalla no se apaga mientras se lee y al salir todo vuelve a ser como antes
    // (las barras del sistema se vuelven a mostrar). Cambiar entre «con el menú» y «siempre ocultas» no falla.
    @Test fun t11_fullscreenOnlyWhileReading() {
        var reading by mutableStateOf(true)
        var bars by mutableStateOf(false)
        lateinit var view: android.view.View
        rule.setContent {
            view = LocalView.current
            if (reading) ImmersiveMode(showSystemBars = bars)
        }
        rule.waitForIdle()
        assertTrue(view.keepScreenOn)
        bars = true
        rule.waitForIdle()
        bars = false
        rule.waitForIdle()
        assertTrue(view.keepScreenOn)
        reading = false
        rule.waitForIdle()
        assertFalse(view.keepScreenOn)
    }

    private fun zoomList(zoom: VerticalZoomState, taps: IntArray, moved: IntArray, state: (LazyListState) -> Unit) {
        rule.setContent {
            val list = rememberLazyListState()
            state(list)
            // Como en el lector: los gestos en la caja (sin ampliar), la lista ampliada dentro.
            Box(Modifier.fillMaxSize().clipToBounds().testTag("lista-vertical").verticalZoom(zoom, list) { moved[0]++ }) {
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize().verticalZoomLayer(zoom).clickable { taps[0]++ },
                ) {
                    items(30) { i ->
                        Box(Modifier.fillMaxWidth().height(400.dp).background(if (i % 2 == 0) Color.Gray else Color.DarkGray))
                    }
                }
            }
        }
    }

    // 9: con dos dedos se amplía; sin zoom un dedo desplaza la lista y un toque sigue siendo un toque.
    @Test fun t09_pinchZoomsAndNormalScrollIsUntouched() {
        val zoom = VerticalZoomState()
        val taps = IntArray(1)
        val moved = IntArray(1)
        lateinit var list: LazyListState
        zoomList(zoom, taps, moved) { list = it }
        val node = rule.onNodeWithTag("lista-vertical")

        // Sin zoom: desplazar y tocar, como siempre.
        node.performTouchInput { swipeUp() }
        rule.waitForIdle()
        assertTrue("la lista se desplaza", list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)
        assertEquals(1f, zoom.scale, 0f)
        val scrolled = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        node.performClick()
        rule.waitForIdle()
        assertEquals(1, taps[0])
        assertFalse(zoom.zoomed)

        // Pellizcar: amplía, sin desplazar la lista.
        node.performTouchInput {
            pinch(center - Offset(20f, 0f), center - Offset(150f, 0f), center + Offset(20f, 0f), center + Offset(150f, 0f))
        }
        rule.waitForIdle()
        assertTrue("amplía: ${zoom.scale}", zoom.zoomed)
        assertTrue(zoom.scale <= VerticalZoomState.MAX)
        assertEquals(scrolled, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)

        // Sin zoom, el desplazamiento es el de la lista (no pasa por el zoom).
        assertEquals(0, moved[0])
        // Ampliada, un dedo mueve la vista y lo que sobra desplaza la lista, como movimiento del usuario
        // (cuenta para lo leído igual que arrastrar sin zoom).
        val before = zoom.offsetY
        repeat(3) { node.performTouchInput { swipeUp() } }
        rule.waitForIdle()
        assertTrue("la vista ampliada baja: $before → ${zoom.offsetY}", zoom.offsetY < before)
        assertTrue(zoom.zoomed)
        assertTrue("la lista avanza", (list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset) != scrolled)
        assertTrue(moved[0] > 0)

        // «Quitar zoom» vuelve a la vista normal.
        zoom.reset()
        rule.waitForIdle()
        assertFalse(zoom.zoomed)
        assertEquals(0f, zoom.offsetX, 0f)
        assertEquals(0f, zoom.offsetY, 0f)
    }

    // 9: las cuentas del zoom: el punto pellizcado no se mueve, hay un máximo, la vista no sale de la página y
    // lo que sobra por arriba o por abajo pasa a la lista.
    @Test fun t09_zoomMath() {
        val size = IntSize(1000, 2000)
        val z = VerticalZoomState()
        assertEquals(0f, z.transform(2f, Offset.Zero, Offset(500f, 1000f), size), 0f)
        assertEquals(2f, z.scale, 0.001f)
        // El punto (500, 1000) sigue bajo los dedos: 500·2 + offsetX = 500.
        assertEquals(-500f, z.offsetX, 0.01f)
        assertEquals(-1000f, z.offsetY, 0.01f)
        // Nunca más del máximo.
        z.transform(10f, Offset.Zero, Offset(500f, 1000f), size)
        assertEquals(VerticalZoomState.MAX, z.scale, 0.001f)
        // A un lado: no se sale por la izquierda ni por la derecha.
        z.panBy(Offset(10_000f, 0f), size)
        assertEquals(0f, z.offsetX, 0f)
        z.panBy(Offset(-10_000f, 0f), size)
        assertEquals(-(VerticalZoomState.MAX - 1f) * size.width, z.offsetX, 0.01f)
        // Abajo del todo de la vista: seguir subiendo el dedo avanza la lista (en píxeles sin zoom).
        val bottom = -(VerticalZoomState.MAX - 1f) * size.height
        z.panBy(Offset(0f, bottom - z.offsetY), size)
        assertEquals(bottom, z.offsetY, 0.01f)
        assertEquals(100f / VerticalZoomState.MAX, z.panBy(Offset(0f, -100f), size), 0.01f)
        // Arriba del todo: bajar el dedo retrocede la lista.
        z.panBy(Offset(0f, 100_000f), size)
        assertEquals(0f, z.offsetY, 0f)
        assertEquals(-100f / VerticalZoomState.MAX, z.panBy(Offset(0f, 100f), size), 0.01f)
        // Alejar del todo vuelve a la vista normal.
        z.transform(0.01f, Offset.Zero, Offset(500f, 1000f), size)
        assertFalse(z.zoomed)
        assertEquals(0f, z.offsetX, 0f)
        assertEquals(0f, z.offsetY, 0f)
    }

    // 9 y 16: con zoom, lo leído y el final del capítulo son lo que se ve en la vista ampliada. Ampliar la
    // parte de arriba de la última página no da el capítulo por terminado; sin zoom, todo como antes.
    @Test fun t09_zoomOnlyCountsWhatTheZoomedViewShows() {
        fun seen(items: List<SeenItem>, scale: Float = 1f, offsetY: Float = 0f, firstIndex: Int = 0, firstScroll: Int = 0, lastIndex: Int = 1) =
            seenView(items, 0, 1600, firstIndex, firstScroll, lastIndex, lastSettled = true, scale = scale, offsetY = offsetY, tolerance = 8)

        // Sin zoom: las mismas cuentas que antes (primera página, altura en ella, última visible, final).
        val two = listOf(SeenItem(0, -100, 1000), SeenItem(1, 900, 1000))
        assertEquals(SeenView(first = 0, offset = 100, lastVisible = 1, endVisible = false), seen(two, firstScroll = 100))
        val endInView = listOf(SeenItem(0, -500, 1000), SeenItem(1, 500, 1000))
        assertTrue(seen(endInView, firstScroll = 500).endVisible)

        // La última página (de 1000 px) cabe entera en la pantalla, pero ampliada 3× solo se ve su parte de
        // arriba: no es el final.
        val last = listOf(SeenItem(1, 0, 1000))
        assertTrue(seen(last, firstIndex = 1).endVisible)
        val top = seen(last, scale = 3f, offsetY = 0f, firstIndex = 1)
        assertFalse(top.endVisible)
        assertEquals(SeenView(first = 1, offset = 0, lastVisible = 1, endVisible = false), top)
        // Bajando la vista ampliada hasta ver el borde inferior de la página, sí.
        val bottom = seen(last, scale = 3f, offsetY = -1800f, firstIndex = 1)
        assertTrue(bottom.endVisible)
        assertEquals(600, bottom.offset)

        // Con zoom, la última página visible es la que se ve ampliada, no la que hay más abajo en la lista.
        val zoomedTop = seen(two, scale = 3f, offsetY = 0f, firstScroll = 100)
        assertEquals(0, zoomedTop.lastVisible)
        assertEquals(100, zoomedTop.offset)
        assertFalse(zoomedTop.endVisible)
    }
}
