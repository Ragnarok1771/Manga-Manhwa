package com.mangamanhwa.app.data

/**
 * Imágenes mínimas pero estructuralmente válidas para las pruebas de descargas (complemento de M2 §3:
 * las descargas ya no aceptan cualquier contenido). No se decodifican: llevan la firma, la cabecera con
 * dimensiones y el final de cada formato, con [payload] dentro para distinguirlas entre sí.
 */
object TestImages {
    /** JPEG: SOI, SOF0 (16×16), SOS, datos y EOI. */
    fun jpeg(payload: ByteArray = ByteArray(0)): ByteArray {
        val head = bytes(
            0xFF, 0xD8,
            0xFF, 0xC0, 0x00, 0x11, 0x08, 0x00, 0x10, 0x00, 0x10, 0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
            0xFF, 0xDA, 0x00, 0x0C, 0x03, 0x01, 0x00, 0x02, 0x11, 0x03, 0x11, 0x00, 0x3F, 0x00,
        )
        // Dentro de los datos, 0xFF no puede ir suelto: se cambia por 0xFE.
        val body = payload.map { if (it == 0xFF.toByte()) 0xFE.toByte() else it }.toByteArray()
        return head + body + bytes(0xFF, 0xD9)
    }

    fun jpeg(text: String) = jpeg(text.toByteArray())

    /** PNG: firma, IHDR (w×h), un IDAT con [payload] e IEND. Los CRC no se comprueban al validar. */
    fun png(payload: ByteArray = ByteArray(0), w: Int = 16, h: Int = 16): ByteArray {
        val sig = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val ihdr = chunk("IHDR", be32(w) + be32(h) + bytes(8, 6, 0, 0, 0))
        return sig + ihdr + chunk("IDAT", payload) + chunk("IEND", ByteArray(0))
    }

    /** GIF89a w×h con el final (0x3B). */
    fun gif(w: Int = 16, h: Int = 16): ByteArray =
        "GIF89a".toByteArray() + le16(w) + le16(h) + bytes(0x00, 0x00, 0x00) + bytes(0x2C, 0, 0, 0, 0, 0x10, 0, 0x10, 0, 0, 0x02, 0x02, 0x44, 0x01, 0x00) + bytes(0x3B)

    /** WebP sin pérdida (VP8L) w×h, con el tamaño RIFF correcto. */
    fun webp(w: Int = 16, h: Int = 16): ByteArray {
        val bits = ((w - 1) and 0x3FFF) or (((h - 1) and 0x3FFF) shl 14)
        val vp8l = bytes(0x2F) + le32(bits) + ByteArray(8)
        val chunk = "VP8L".toByteArray() + le32(vp8l.size) + vp8l
        val body = "WEBP".toByteArray() + chunk
        return "RIFF".toByteArray() + le32(body.size) + body
    }

    /** AVIF: cajas ftyp y mdat completas. */
    fun avif(): ByteArray {
        val ftyp = be32(20) + "ftypavif".toByteArray() + be32(0) + "mif1".toByteArray()
        val mdat = be32(16) + "mdat".toByteArray() + ByteArray(8) { 7 }
        return ftyp + mdat
    }

    private fun chunk(type: String, data: ByteArray) = be32(data.size) + type.toByteArray() + data + ByteArray(4)
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun be32(v: Int) = bytes(v ushr 24 and 0xFF, v ushr 16 and 0xFF, v ushr 8 and 0xFF, v and 0xFF)
    private fun le32(v: Int) = bytes(v and 0xFF, v ushr 8 and 0xFF, v ushr 16 and 0xFF, v ushr 24 and 0xFF)
    private fun le16(v: Int) = bytes(v and 0xFF, v ushr 8 and 0xFF)
}
