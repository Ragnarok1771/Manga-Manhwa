package com.mangamanhwa.app.data

import android.content.Context
import com.mangamanhwa.app.data.mal.MalClient
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Llaves de MyAnimeList: se guardan cifradas (aquí con un cifrado simulado, no con Android Keystore). */
@RunWith(RobolectricTestRunner::class)
class MalTokensTest {
    private val context = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(MalClient.PREFS, Context.MODE_PRIVATE)

    @After fun tearDown() {
        prefs.edit().clear().commit()
    }

    private fun oldVersionSession() = prefs.edit()
        .putString("access", "llave-acceso").putString("refresh", "llave-renovar").putString("user", "lector")
        .putLong("expires", System.currentTimeMillis() + 3_600_000).commit()

    /** Una sesión guardada sin cifrar por una versión anterior se cifra al arrancar y el original se borra. */
    @Test fun plainTokensAreSealedOnStart() {
        oldVersionSession()
        val client = MalClient(context, OkHttpClient(), FakeTokenCipher())
        assertTrue(client.connected)
        assertNull(prefs.getString("access", null))
        assertNull(prefs.getString("refresh", null))
        val sealed = prefs.getString("access_sealed", null)!!
        assertNotEquals("llave-acceso", sealed)
        assertFalse(prefs.all.values.any { it == "llave-acceso" || it == "llave-renovar" })
        assertEquals("llave-acceso", FakeTokenCipher().decrypt(sealed))
    }

    /** Si el móvil no puede cifrar, la sesión sin cifrar se borra igualmente (hay que volver a conectar). */
    @Test fun plainTokensAreDroppedIfTheyCannotBeSealed() {
        oldVersionSession()
        val client = MalClient(context, OkHttpClient(), FakeTokenCipher(broken = true))
        assertFalse(client.connected)
        assertFalse(prefs.all.values.any { it == "llave-acceso" || it == "llave-renovar" })
    }

    /** Desconectar borra las llaves. */
    @Test fun logoutRemovesTokens() {
        oldVersionSession()
        val client = MalClient(context, OkHttpClient(), FakeTokenCipher())
        client.logout()
        assertFalse(client.connected)
        assertNull(prefs.getString("access_sealed", null))
        assertNull(prefs.getString("refresh_sealed", null))
    }
}
