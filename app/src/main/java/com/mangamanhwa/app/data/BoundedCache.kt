package com.mangamanhwa.app.data

import java.util.Collections

/**
 * Caché en memoria con tope: al pasar de [max] entradas se olvidan las que hace más que no se usan.
 * Antes las cachés crecían sin límite mientras la app seguía abierta (con 200 extensiones, miles de obras).
 * Es segura entre hilos (putIfAbsent y merge incluidos); no se debe recorrer sin sincronizar.
 */
fun <K, V> boundedCache(max: Int): MutableMap<K, V> = Collections.synchronizedMap(
    object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > max
    },
)
