package com.mangamanhwa.app.ui.tutorials

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mangamanhwa.app.R

/** Cuándo se muestra la bienvenida (revisión v1.0.89 §15). */
object WelcomeGate {
    /**
     * Solo en una instalación nueva ([firstInstall] igual a [lastUpdate]: Android los pone iguales al
     * instalar y cambia el segundo en cada actualización) y si aún no se mostró en este móvil ([seen]).
     * Al actualizar Shiori no aparece; se puede ver cuando se quiera desde Tutoriales. Sin datos del
     * paquete (0) no se muestra.
     */
    fun shouldShow(seen: Boolean?, firstInstall: Long, lastUpdate: Long): Boolean =
        seen == null && firstInstall > 0 && firstInstall == lastUpdate

    /** Solo pruebas: fechas de instalación y actualización simuladas. */
    @Volatile internal var testInstallTimes: Pair<Long, Long>? = null

    /** Cuándo se instaló Shiori y cuándo se actualizó por última vez (0 si no se sabe). */
    fun installTimes(context: android.content.Context): Pair<Long, Long> = testInstallTimes
        ?: runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
            ?.let { it.firstInstallTime to it.lastUpdateTime }
        ?: (0L to 0L)
}

/** El icono oficial de Shiori (el mismo del lanzador: fondo y figura). */
@Composable
fun ShioriLogo(size: Int = 112) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.26f).dp)).background(colorResource(R.color.ic_launcher_background)),
    ) {
        // La figura del icono adaptable deja un margen de seguridad: se amplía para llenar el recuadro.
        Image(
            painterResource(R.mipmap.ic_launcher_foreground),
            contentDescription = "Icono de Shiori",
            modifier = Modifier.requiredSize((size * 1.5f).dp),
        )
    }
}

/**
 * Bienvenida de la primera instalación: icono, nombre, frase y una explicación breve, con «Aprender a
 * usar Shiori» (abre los tutoriales) y «Omitir por ahora». No obliga a nada y no vuelve a salir sola.
 */
@Composable
fun WelcomeScreen(onLearn: () -> Unit, onSkip: () -> Unit) {
    Dialog(
        onDismissRequest = onSkip,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        WelcomeContent(onLearn, onSkip)
    }
}

@Composable
fun WelcomeContent(onLearn: () -> Unit, onSkip: () -> Unit) {
    Surface(Modifier.fillMaxSize().testTag("welcome"), color = MaterialTheme.colorScheme.background) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 24.dp),
        ) {
            Spacer(Modifier.height(32.dp))
            ShioriLogo()
            Spacer(Modifier.height(20.dp))
            Text("Shiori", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(
                "Tu próxima historia comienza aquí",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(
                "Lector y biblioteca de manga, manhwa y manhua para Android. Busca obras en MangaDex y en las " +
                    "extensiones que tú elijas, guárdalas con su estado y léelas en español.",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 24.dp).fillMaxWidth()) {
                Feature(Icons.Outlined.CollectionsBookmark, "Tu biblioteca, tu progreso y tus avisos de capítulos nuevos.")
                Feature(Icons.AutoMirrored.Outlined.MenuBook, "Lector por páginas o en scroll vertical que recuerda dónde te quedaste.")
                Feature(Icons.Outlined.WifiOff, "Descargas para leer sin conexión. Sin cuentas obligatorias.")
            }
            Spacer(Modifier.height(32.dp).weight(1f, fill = false))
            Button(onClick = onLearn, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("welcome_learn")) {
                Icon(Icons.Outlined.School, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Aprender a usar Shiori")
            }
            TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("welcome_skip")) {
                Text("Omitir por ahora")
            }
            Text(
                "Puedes volver a verla en Tutoriales (Inicio o Ajustes).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun Feature(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
