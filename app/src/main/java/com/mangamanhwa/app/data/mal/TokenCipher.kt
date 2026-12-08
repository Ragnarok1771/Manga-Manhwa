package com.mangamanhwa.app.data.mal

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Cifra y descifra las llaves de acceso de MyAnimeList antes de guardarlas en el móvil. */
interface TokenCipher {
    fun encrypt(plain: String): String

    /** Lanza una excepción si el texto no se puede descifrar (clave perdida o texto dañado). */
    fun decrypt(sealed: String): String
}

/**
 * Cifrado AES-256-GCM con una clave de Android Keystore: la clave se crea dentro del móvil, nunca
 * sale de él y no entra en ninguna copia de seguridad. Sin esa clave, los textos guardados no sirven.
 */
class KeystoreTokenCipher(private val alias: String = ALIAS) : TokenCipher {
    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(iv + sealed, Base64.NO_WRAP)
    }

    override fun decrypt(sealed: String): String {
        require(sealed.startsWith(PREFIX)) { "Formato desconocido" }
        val bytes = Base64.decode(sealed.removePrefix(PREFIX), Base64.NO_WRAP)
        require(bytes.size > IV_BYTES) { "Texto dañado" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        return String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
    }

    /** La clave ya cargada (cargar el almacén de claves en cada petición es lento). */
    @Volatile private var cached: SecretKey? = null

    @Synchronized
    private fun key(): SecretKey {
        cached?.let { return it }
        return loadOrCreate().also { cached = it }
    }

    private fun loadOrCreate(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "shiori_mal_tokens"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val PREFIX = "v1:"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
