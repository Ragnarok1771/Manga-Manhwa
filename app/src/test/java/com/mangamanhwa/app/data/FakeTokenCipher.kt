package com.mangamanhwa.app.data

import com.mangamanhwa.app.data.mal.TokenCipher

/**
 * Cifrado de prueba: Robolectric no tiene Android Keystore. Transforma el texto de forma reversible
 * para comprobar que nunca se guarda tal cual. [broken] simula una clave perdida.
 */
class FakeTokenCipher(var broken: Boolean = false) : TokenCipher {
    override fun encrypt(plain: String): String {
        if (broken) error("Keystore no disponible")
        return "fake:" + java.util.Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
    }

    override fun decrypt(sealed: String): String {
        if (broken || !sealed.startsWith("fake:")) error("No se puede descifrar")
        return String(java.util.Base64.getDecoder().decode(sealed.removePrefix("fake:"))).reversed()
    }
}
