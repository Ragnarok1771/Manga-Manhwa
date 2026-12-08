package com.mangamanhwa.app

import com.mangamanhwa.app.ui.update.downloadText
import org.junit.Assert.assertEquals
import org.junit.Test

/** Texto del progreso al actualizar (un "%" mal puesto cerraba la app al pulsar "Actualizar ahora"). */
class UpdateTextTest {
    @Test fun showsPercentAndMegabytes() {
        val size = 7L * 1_048_576
        assertEquals("Descargando… 0 % (0,0 de 7,0 MB)", downloadText(0f, size))
        assertEquals("Descargando… 50 % (3,5 de 7,0 MB)", downloadText(0.5f, size))
        assertEquals("Descargando… 100 % (7,0 de 7,0 MB)", downloadText(1f, size))
    }

    @Test fun worksWithoutKnownSize() {
        assertEquals("Descargando… 42 %", downloadText(0.42f, 0))
        assertEquals("Descargando… 100 %", downloadText(3f, -1))
    }
}
