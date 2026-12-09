package com.mangamanhwa.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** El día local y la zona horaria de ahora. */
data class LocalDay(val date: LocalDate, val zone: ZoneId) {
    companion object {
        fun now(): LocalDay = ZoneId.systemDefault().let { LocalDay(LocalDate.now(it), it) }
    }
}

/**
 * El día local de hoy, compartido por Biblioteca, Inicio y Calendario (auditoría v1.0.62 §9): cambia a
 * medianoche, al cambiar la zona horaria o la hora del teléfono y al volver a la app, para que la
 * etiqueta "NUEVO" desaparezca a la vez en todas las pantallas.
 */
object Today {
    private val _day = MutableStateFlow(LocalDay.now())
    val day: StateFlow<LocalDay> = _day.asStateFlow()

    /** Vuelve a mirar la fecha y la zona (no hace nada si no han cambiado). */
    fun refresh() {
        _day.value = LocalDay.now()
    }

    /** Lo pone en marcha la app: avisos del sistema y un despertar a cada medianoche. */
    fun init(context: Context, scope: CoroutineScope) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                context.applicationContext, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        scope.launch {
            while (true) {
                delay(millisToNextMidnight())
                refresh()
            }
        }
    }

    /** Hasta la próxima medianoche local (y un segundo de margen). */
    fun millisToNextMidnight(now: ZonedDateTime = ZonedDateTime.now()): Long {
        val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        return (java.time.Duration.between(now, next).toMillis() + 1_000).coerceIn(1_000, 25 * 3_600_000L)
    }
}
