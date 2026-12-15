package com.mangamanhwa.app.data.download

/**
 * Validación de una imagen antes de guardarla en un capítulo descargado (complemento de M2 §3). Se mira
 * el contenido real, no la cabecera HTTP Content-Type: la firma del formato, que su cabecera sea legible
 * (con unas dimensiones válidas) y que el archivo no esté cortado. No se decodifica la imagen (sería
 * lento y gastaría memoria): solo se leen unos pocos bytes del principio y del final.
 *
 * Formatos admitidos: los que el lector de Shiori muestra en Android: JPEG, PNG, GIF, WebP y BMP en
 * todos; HEIF desde Android 9 y AVIF desde Android 12, que son las versiones que traen su decodificador
 * (M3 §4: antes se aceptaban en cualquier versión; en un Android anterior el capítulo se habría guardado
 * sin poder verse). Una página web, un JSON de error, un archivo vacío, cortado o de un formato que este
 * Android no abre no se acepta.
 *
 * Es una comprobación estructural: descarta lo que seguro no es una imagen entera, pero no garantiza que
 * la imagen se decodifique sin errores (unos datos dañados en mitad del archivo solo se ven al dibujarla).
 * Decodificar cada página para comprobarlo costaría tiempo y memoria en cada descarga.
 */
object ImageCheck {
    enum class Format(val extension: String) {
        JPEG("jpg"), PNG("png"), GIF("gif"), WEBP("webp"), BMP("bmp"), HEIF("heic"), AVIF("avif"),
    }

    sealed interface Result {
        data class Valid(val format: Format, val width: Int?, val height: Int?) : Result
        data class Invalid(val reason: String) : Result
    }

    const val EMPTY = "La imagen llegó vacía."
    const val TEXT = "La web devolvió una página en lugar de la imagen"
    const val UNKNOWN = "El archivo recibido no es una imagen que Shiori pueda mostrar."
    const val TRUNCATED = "La imagen llegó cortada (incompleta)."
    const val CORRUPT = "La imagen está dañada (su cabecera no se puede leer)."

    /** Primera versión de Android (API) que decodifica cada formato (las demás, todas las que admite Shiori). */
    fun minSdk(format: Format): Int = when (format) {
        Format.HEIF -> 28 // Android 9: ImageDecoder y BitmapFactory leen HEIF.
        Format.AVIF -> 31 // Android 12: decodificador AVIF del sistema.
        else -> 0
    }

    /** «La imagen está en formato AVIF, que este Android no puede mostrar (hace falta Android 12 o posterior).» */
    fun unsupported(format: Format): String {
        val name = if (format == Format.HEIF) "HEIF" else format.name
        val android = when (minSdk(format)) {
            28 -> "Android 9"
            31 -> "Android 12"
            else -> "un Android más reciente"
        }
        return "La imagen está en formato $name, que este Android no puede mostrar (hace falta $android o posterior)."
    }

    /** [sdk]: la versión de Android en la que se va a mostrar (la de este móvil). */
    fun check(bytes: ByteArray, sdk: Int = android.os.Build.VERSION.SDK_INT): Result {
        val result = structure(bytes)
        if (result is Result.Valid && sdk < minSdk(result.format)) return Result.Invalid(unsupported(result.format))
        return result
    }

    private fun structure(bytes: ByteArray): Result {
        if (bytes.isEmpty()) return Result.Invalid(EMPTY)
        if (looksLikeText(bytes)) return Result.Invalid(TEXT)
        return when (formatOf(bytes)) {
            Format.JPEG -> jpeg(bytes)
            Format.PNG -> png(bytes)
            Format.GIF -> gif(bytes)
            Format.WEBP -> webp(bytes)
            Format.BMP -> bmp(bytes)
            Format.HEIF -> isoBox(bytes, Format.HEIF)
            Format.AVIF -> isoBox(bytes, Format.AVIF)
            null -> Result.Invalid(UNKNOWN)
        }
    }

    fun isValid(bytes: ByteArray, sdk: Int = android.os.Build.VERSION.SDK_INT) = check(bytes, sdk) is Result.Valid

    /** El formato por su firma (los primeros bytes), o null si no es uno admitido. */
    fun formatOf(b: ByteArray): Format? = when {
        b.size >= 3 && b.u(0) == 0xFF && b.u(1) == 0xD8 && b.u(2) == 0xFF -> Format.JPEG
        b.size >= 8 && b.startsWith(PNG_SIGNATURE) -> Format.PNG
        b.size >= 6 && (b.ascii(0, 6) == "GIF87a" || b.ascii(0, 6) == "GIF89a") -> Format.GIF
        b.size >= 12 && b.ascii(0, 4) == "RIFF" && b.ascii(8, 4) == "WEBP" -> Format.WEBP
        b.size >= 26 && b.ascii(0, 2) == "BM" -> Format.BMP
        b.size >= 12 && b.ascii(4, 4) == "ftyp" -> when (b.ascii(8, 4)) {
            "avif", "avis" -> Format.AVIF
            "heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1" -> Format.HEIF
            else -> null
        }
        else -> null
    }

    /** Extensión para el archivo del capítulo («img» si no es una imagen admitida). */
    fun extensionOf(bytes: ByteArray): String = formatOf(bytes)?.extension ?: "img"

    /** Texto (HTML, XML o JSON) en vez de una imagen: empieza, tras espacios, por «<», «{» o «[». */
    fun looksLikeText(bytes: ByteArray): Boolean {
        val first = bytes.asSequence().take(256).firstOrNull { it != ' '.code.toByte() && it != '\n'.code.toByte() && it != '\r'.code.toByte() && it != '\t'.code.toByte() && it != 0xEF.toByte() && it != 0xBB.toByte() && it != 0xBF.toByte() }
        return first == '<'.code.toByte() || first == '{'.code.toByte() || first == '['.code.toByte()
    }

    // --- Cada formato ---

    private fun jpeg(b: ByteArray): Result {
        // Los segmentos de la cabecera hasta el que da las dimensiones (SOFn).
        var i = 2
        var size: Pair<Int, Int>? = null
        while (i + 4 <= b.size) {
            if (b.u(i) != 0xFF) return Result.Invalid(CORRUPT)
            val marker = b.u(i + 1)
            when {
                marker == 0xFF -> { i++; continue } // relleno
                marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01 -> { i += 2; continue }
                marker == 0xD9 || marker == 0xDA -> break // fin o datos de la imagen: ya sin cabecera
            }
            val length = b.u16(i + 2)
            if (length < 2) return Result.Invalid(CORRUPT)
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (i + 9 > b.size) return Result.Invalid(TRUNCATED)
                size = b.u16(i + 7) to b.u16(i + 5)
                break
            }
            i += 2 + length
        }
        val (w, h) = size ?: return Result.Invalid(if (i + 4 > b.size) TRUNCATED else CORRUPT)
        if (w <= 0 || h <= 0) return Result.Invalid(CORRUPT)
        // Termina con FFD9 (a veces le sigue algo de relleno).
        val from = maxOf(2, b.size - TAIL)
        val ends = (b.size - 2 downTo from).any { b.u(it) == 0xFF && b.u(it + 1) == 0xD9 }
        return if (ends) Result.Valid(Format.JPEG, w, h) else Result.Invalid(TRUNCATED)
    }

    private fun png(b: ByteArray): Result {
        if (b.size < 33) return Result.Invalid(TRUNCATED)
        if (b.ascii(12, 4) != "IHDR") return Result.Invalid(CORRUPT)
        val w = b.u32(16)
        val h = b.u32(20)
        if (w <= 0 || h <= 0) return Result.Invalid(CORRUPT)
        // El último bloque es IEND (12 bytes al final).
        val from = maxOf(8, b.size - TAIL)
        val ends = (b.size - 8 downTo from).any { b.ascii(it, 4) == "IEND" }
        return if (ends) Result.Valid(Format.PNG, w, h) else Result.Invalid(TRUNCATED)
    }

    private fun gif(b: ByteArray): Result {
        if (b.size < 14) return Result.Invalid(TRUNCATED)
        val w = b.u16le(6)
        val h = b.u16le(8)
        if (w <= 0 || h <= 0) return Result.Invalid(CORRUPT)
        // Termina con 0x3B (puede haber ceros de relleno detrás).
        val last = (b.size - 1 downTo maxOf(13, b.size - TAIL)).firstOrNull { b[it] != 0.toByte() }
        return if (last != null && b.u(last) == 0x3B) Result.Valid(Format.GIF, w, h) else Result.Invalid(TRUNCATED)
    }

    private fun webp(b: ByteArray): Result {
        val declared = b.u32le(4).toLong() + 8
        if (declared > b.size) return Result.Invalid(TRUNCATED)
        if (b.size < 30) return Result.Invalid(TRUNCATED)
        val size: Pair<Int, Int>? = when (b.ascii(12, 4)) {
            "VP8 " -> if (b.u(23) == 0x9D && b.u(24) == 0x01 && b.u(25) == 0x2A) (b.u16le(26) and 0x3FFF) to (b.u16le(28) and 0x3FFF) else null
            "VP8L" -> if (b.u(20) == 0x2F) {
                val bits = b.u32le(21)
                ((bits and 0x3FFF) + 1) to (((bits ushr 14) and 0x3FFF) + 1)
            } else null
            "VP8X" -> (b.u24le(24) + 1) to (b.u24le(27) + 1)
            else -> null
        }
        val (w, h) = size ?: return Result.Invalid(CORRUPT)
        return if (w > 0 && h > 0) Result.Valid(Format.WEBP, w, h) else Result.Invalid(CORRUPT)
    }

    private fun bmp(b: ByteArray): Result {
        val declared = b.u32le(2).toLong()
        if (declared > b.size) return Result.Invalid(TRUNCATED)
        val w = b.u32le(18)
        val h = kotlin.math.abs(b.u32le(22))
        return if (w > 0 && h > 0) Result.Valid(Format.BMP, w, h) else Result.Invalid(CORRUPT)
    }

    /** HEIF y AVIF (cajas ISO): todas las cajas de primer nivel caben en el archivo y hay datos («mdat»). */
    private fun isoBox(b: ByteArray, format: Format): Result {
        var i = 0
        var data = false
        while (i + 8 <= b.size) {
            var size = b.u32(i).toLong() and 0xFFFFFFFFL
            val type = b.ascii(i + 4, 4)
            if (size == 1L) {
                if (i + 16 > b.size) return Result.Invalid(TRUNCATED)
                size = ((b.u32(i + 8).toLong() and 0xFFFFFFFFL) shl 32) or (b.u32(i + 12).toLong() and 0xFFFFFFFFL)
            } else if (size == 0L) {
                size = (b.size - i).toLong()
            }
            if (size < 8) return Result.Invalid(CORRUPT)
            if (i + size > b.size) return Result.Invalid(TRUNCATED)
            if (type == "mdat") data = true
            i += size.toInt()
        }
        return if (data) Result.Valid(format, null, null) else Result.Invalid(TRUNCATED)
    }

    // --- Lectura de bytes ---

    /** Hasta dónde se busca el final de un archivo (el marcador de fin puede llevar relleno detrás). */
    private const val TAIL = 4_096

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A)

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = (u(i) shl 8) or u(i + 1)
    private fun ByteArray.u16le(i: Int) = u(i) or (u(i + 1) shl 8)
    private fun ByteArray.u24le(i: Int) = u(i) or (u(i + 1) shl 8) or (u(i + 2) shl 16)
    private fun ByteArray.u32(i: Int) = (u(i) shl 24) or (u(i + 1) shl 16) or (u(i + 2) shl 8) or u(i + 3)
    private fun ByteArray.u32le(i: Int) = u(i) or (u(i + 1) shl 8) or (u(i + 2) shl 16) or (u(i + 3) shl 24)
    private fun ByteArray.ascii(i: Int, n: Int) = if (i + n <= size) String(this, i, n, Charsets.ISO_8859_1) else ""
    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
}
