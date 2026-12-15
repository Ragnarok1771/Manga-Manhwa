package com.mangamanhwa.app.ui.reader

import android.graphics.Bitmap

/**
 * Robolectric (gráficos nativos) prepara sus referencias a los búferes de Java (java.nio) la primera vez
 * que una operación gráfica los usa. Si esa primera vez ocurre en un hilo de Coil que decodifica una
 * imagen, a veces aborta todo el proceso de pruebas («Class not found: java/nio/FloatBuffer»). Llamar a
 * esto al preparar la prueba hace esa preparación en el hilo de la prueba. Solo afecta a las pruebas.
 */
object NativeGraphics {
    fun warmUp() {
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
            copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
            recycle()
        }
    }
}
