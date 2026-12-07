package com.mangamanhwa.app.data.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast
import androidx.core.content.IntentCompat

/** Estado de la instalación en curso, para que la ventana de actualización lo muestre. */
object InstallStatus {
    /** Mensaje de error de la última instalación, "" si el usuario la canceló, null si nada. */
    val result = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/** Recibe el resultado de la instalación de una actualización. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            // Android necesita que el usuario confirme: se abre su pantalla de instalación.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(it) }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> InstallStatus.result.value = "" // El usuario canceló.
            else -> {
                val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                InstallStatus.result.value = "Android no pudo instalarla. $reason".trim()
                Toast.makeText(
                    context,
                    "No se pudo instalar la actualización. $reason".trim(),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }
}
