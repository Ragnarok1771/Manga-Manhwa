package com.mangamanhwa.app.data.extensions

import android.os.Build
import dalvik.system.DelegateLastClassLoader
import dalvik.system.PathClassLoader
import java.net.URL
import java.util.Collections
import java.util.Enumeration

/**
 * ClassLoader de una extensión: primero las clases del sistema, luego las de la extensión y por último
 * las de Shiori (la API de Mihon). Adaptado de Mihon (Apache 2.0).
 */
internal fun delegateLastClassLoader(dexPath: String, parent: ClassLoader): ClassLoader =
    if (Build.VERSION.SDK_INT >= 37) {
        DelegateLastClassLoader(dexPath, null, parent)
    } else {
        DelegateLastPathClassLoader(dexPath, parent)
    }

/** Saber qué extensión cargó una clase (para atribuirle un fallo aunque sus clases estén ofuscadas). */
internal interface LoadedClasses {
    fun hasLoaded(name: String): Boolean
}

private val findLoaded by lazy {
    runCatching {
        ClassLoader::class.java.getDeclaredMethod("findLoadedClass", String::class.java).apply { isAccessible = true }
    }.getOrNull()
}

/** Si [this] ya cargó la clase [name] (sin cargarla). */
internal fun ClassLoader.hasLoaded(name: String): Boolean = when (this) {
    is LoadedClasses -> hasLoaded(name)
    else -> runCatching { findLoaded?.invoke(this, name) != null }.getOrDefault(false)
}

private class DelegateLastPathClassLoader(dexPath: String, parent: ClassLoader) :
    PathClassLoader(dexPath, null, parent), LoadedClasses {

    override fun hasLoaded(name: String): Boolean = findLoadedClass(name) != null

    private val bootClassLoader: ClassLoader? = Any::class.java.classLoader

    override fun loadClass(name: String?, resolve: Boolean): Class<*> {
        findLoadedClass(name)?.let { return it }
        if (bootClassLoader != null) {
            try {
                return bootClassLoader.loadClass(name)
            } catch (_: ClassNotFoundException) {
            }
        }
        val fromSelf = try {
            return findClass(name)
        } catch (e: ClassNotFoundException) {
            e
        }
        return try {
            parent.loadClass(name)
        } catch (_: ClassNotFoundException) {
            throw fromSelf
        }
    }

    override fun getResource(name: String?): URL? =
        bootClassLoader?.getResource(name) ?: findResource(name) ?: parent?.getResource(name)

    override fun getResources(name: String?): Enumeration<URL> {
        val resources = buildList {
            bootClassLoader?.getResources(name)?.let { addAll(it.toList()) }
            findResources(name)?.let { addAll(it.toList()) }
            parent?.getResources(name)?.let { addAll(it.toList()) }
        }
        return Collections.enumeration(resources)
    }
}
