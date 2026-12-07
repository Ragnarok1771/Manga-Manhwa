package com.mangamanhwa.app.data.extensions

import android.app.Application
import android.content.Context
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory

/**
 * Lo que las extensiones piden con Injekt (igual que en Mihon): el contexto de la app, el cliente
 * HTTP, Json, ProtoBuf y el motor de JavaScript.
 */
object ExtensionHost {
    @Volatile
    private var initialized = false

    @OptIn(ExperimentalSerializationApi::class)
    fun init(app: Application) {
        if (initialized) return
        initialized = true
        Injekt.addSingleton<Application>(app)
        Injekt.addSingleton<Context>(app)
        Injekt.addSingletonFactory { Json { ignoreUnknownKeys = true; explicitNulls = false } }
        Injekt.addSingletonFactory<ProtoBuf> { ProtoBuf }
        Injekt.addSingletonFactory { NetworkHelper(app) }
        Injekt.addSingletonFactory { JavaScriptEngine(app) }
    }

    /** Cliente con Cloudflare y cookies, el mismo que reciben las extensiones. */
    val network: NetworkHelper get() = Injekt.getInstance(NetworkHelper::class.java)
}
