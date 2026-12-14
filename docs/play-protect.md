# Google Play Protect y la seguridad de las actualizaciones (anexo a M1.2)

**Problema:** cada vez que se actualiza Shiori con un APK, Play Protect pide analizarla o verificarla. Con Repisa (también un APK publicado en GitHub) no pasa.

**Estado: no resuelto.** No se puede declarar resuelto sin comprobar el comportamiento en una actualización real en el teléfono. No se ha cambiado la firma ni la identidad del paquete. No hay nada que desactive, oculte o esquive Play Protect.

## 1. Qué mensaje es

Fuentes oficiales consultadas el 14-12-2026:

1. [Guía para desarrolladores sobre las advertencias de Play Protect](https://developers.google.com/android/play-protect/warning-dev-guidance) (actualizada el 18-08-2026).
2. [Ayuda de Google Play: Play Protect](https://support.google.com/googleplay/answer/2812853).
3. [Verificación de desarrolladores de Android](https://developer.android.com/developer-verification).

El aviso que describe el usuario corresponde a una **app desconocida para Play Protect que pide enviarla a analizar**:

- «Send App for Security Check»: *«This app is unknown to Play Protect…»*;
- o «App Scan Recommended»: *«Play Protect hasn't seen this app before…»*.

Lo que **no** es:

| Tipo de aviso | Por qué no aplica |
|---|---|
| Detección de una app dañina (PHA) | No es esa advertencia. |
| Bloqueo por permisos sensibles en apps instaladas fuera de Play | Aplica a RECEIVE_SMS, READ_SMS, escucha de notificaciones y accesibilidad. Shiori no declara ninguno. |
| Compatibilidad baja | Aplica cuando el targetSdk queda más de 2 versiones por detrás. Shiori usa target 37. |
| Verificación de identidad del desarrollador | Todavía no aplica a apps instaladas fuera de tiendas (ver §5). |

Según la guía oficial:

- Para el usuario, enviar la app a analizar (una vez o siempre) hace desaparecer el aviso.
- **Las apelaciones no sirven para este mensaje** (*«Appeals are not relevant and won't remove this message»*).
- Al desarrollador le recomiendan:
  - revisar la certificación del dispositivo;
  - asegurarse de que Play Protect conoce la app.
- La ayuda de Google Play añade: *«If you're an app developer, you may be asked to send each new version of your app to Google.»*

## 2. Comparación con Repisa

Datos sacados de los APK publicados, con `aapt2` y `apksigner`, y del código público de Repisa (copia de solo lectura).

| Aspecto | Repisa 0.15.11 | Shiori v1.0.97 |
|---|---|---|
| Paquete | `com.repisa.app` | `com.mangamanhwa.app` |
| minSdk / targetSdk | 30 / 35 | 26 / 37 |
| Firma | v2, 1 firmante | v2, 1 firmante (certificado `e96d2d01…f024b8`) |
| R8 (minify) | Sí | Sí |
| Tamaño | 5,7 MB | 8,9 MB |
| Bibliotecas nativas | Solo `libandroidx.graphics.path` (4 ABI) | `quickjs` (motor JS de extensiones), `zstd`, `datastore`, `graphics.path` (ARM) |
| Código extra en el APK | No | `assets/sonda/sonda.jar`: la extensión de prueba del motor, que se carga con el mismo cargador que las extensiones |
| Carga dinámica de código | No | Sí: extensiones elegidas por el usuario, con la firma del repositorio comprobada |
| Permisos sensibles | `PACKAGE_USAGE_STATS`, `SYSTEM_ALERT_WINDOW`, `KILL_BACKGROUND_PROCESSES`, `REQUEST_INSTALL_PACKAGES` | `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION` |
| Cómo se actualiza | Abre el APK con el instalador del sistema (`ACTION_VIEW`) | Sesión de `PackageInstaller` con `USER_ACTION_NOT_REQUIRED` (Android 12+) |
| Ritmo de publicación | versionCode 78 | versionCode 97; 17 publicaciones del 8 al 14-12-2026 |

**Qué se deduce y qué no:**

- **Los permisos no explican la diferencia.** Repisa declara permisos más delicados que Shiori y no recibe el aviso.
- **La firma tampoco.** Las dos usan el esquema v2 con un solo firmante. Una firma correcta no hace que Play Protect «conozca» una versión nueva.
- **Hipótesis sin confirmar**, ordenadas de más a menos probable:
  1. **Cada publicación es un APK nuevo que Play Protect no ha visto.** Shiori publica muy a menudo (varias veces al día), así que cada versión llega sin analizar. Es el caso que describe la ayuda oficial («each new version»).
  2. **El tipo de app.** Shiori carga código de forma dinámica (extensiones y la sonda) y lleva un motor JavaScript nativo. Son rasgos que un análisis automático puede mirar con más cuidado. No hay documentación oficial que lo confirme.
  3. **La forma de instalar.** La sesión de `PackageInstaller` sin confirmación se diferencia del `ACTION_VIEW` de Repisa. La documentación consultada no dice que cambie el aviso.

Ninguna está confirmada: Google no publica los criterios.

## 3. Revisión de seguridad

| Punto | Estado | Cambio en M1.2 |
|---|---|---|
| Permisos | Solo los necesarios. `REQUEST_INSTALL_PACKAGES` y `UPDATE_PACKAGES_WITHOUT_USER_ACTION` son para el actualizador. `POST_NOTIFICATIONS` es para los avisos. `WAKE_LOCK` y `RECEIVE_BOOT_COMPLETED` los usa WorkManager (reprogramar al reiniciar). | Se quita `FOREGROUND_SERVICE`: lo añadía WorkManager y no se usa. |
| Actualizador de Shiori (cierre de M1.2) | Huella SHA-256 válida/ausente/mal formada, redirecciones solo HTTPS en cada salto y firma comparada también en Android 8/8.1 (`docs/m1-2-cierre.md` §3). Pruebas: `UpdateIntegrityTest` (10). No es una solución al aviso de Play Protect. | — |
| Actualizador de Shiori (M1.2) | Solo por HTTPS desde la API de GitHub. Comprueba el tamaño, el paquete, que la versión sea más nueva y la firma igual a la instalada. Android vuelve a comprobar la firma al instalar. | Coincidencia con la **huella SHA-256** que GitHub publica del APK. **Solo HTTPS.** Una firma ilegible ya no se da por buena. Busca en el nombre actual del repositorio. Pruebas: `UpdateIntegrityTest` (4). |
| Extensiones | Solo de repositorios que el usuario añade, sin repositorios predeterminados. Cada APK tiene que estar firmado con la llave del repositorio, y al actualizar con la misma. Si la llave cambió desde una copia de seguridad, no se añade. Siguen el modo seguro, la contención y el control de ABI. | Sin cambios. |
| Ejecución de extensiones | Se cargan solo las activadas, en su cargador propio. Una incompatibilidad confirmada las desactiva. | Sin cambios. |
| Integridad del APK publicado | La CI firma con el certificado de siempre. La entrega comprueba el certificado, el versionCode y la etiqueta. | Sin cambios. |
| Dependencias | OkHttp 5.5.1, Coil 3.6.3, WorkManager 2.12, Compose y Room actuales. | No se usó un analizador de vulnerabilidades: no hay acceso a esas bases de datos en este entorno. |

## 4. Qué se puede hacer (vías oficiales)

1. **Que el usuario envíe la app a analizar** cuando lo pida Play Protect. También puede activar «Mejorar la detección de apps dañinas» en Play Store → perfil → Play Protect → Ajustes, que envía solas las apps desconocidas.
   - Es su decisión.
   - Shiori no la toca ni la sugiere de forma insistente.
2. **Publicar menos versiones.** Cada versión nueva es una app desconocida. Agrupar cambios en menos publicaciones reduce los avisos. Es lo más eficaz que depende del proyecto, y no necesita cuenta ni pago.
3. **Registro oficial de desarrollador fuera de Play** (verificación de desarrolladores de Android). **Requiere una decisión del usuario.**
   - **Cuenta completa:** pago de 25 USD y verificación de identidad.
   - **Cuenta de distribución limitada:** gratuita, sin documento de identidad, hasta 50 dispositivos.

   Hoy **no es obligatorio** para apps instaladas fuera de tiendas (§5). No se ha hecho nada de esto: hace falta una cuenta y la autorización del usuario.
4. **Apelación a Play Protect:** solo para clasificaciones erróneas como dañina. Para «app desconocida» la guía dice que no sirve.

No se ha publicado nada en Google Play ni se ha contratado ningún servicio.

## 5. Calendario de la verificación de desarrolladores

Según la página oficial:

| Fecha | Qué cambia |
|---|---|
| Agosto de 2026 | Herramientas, cuentas limitadas y el flujo avanzado para usuarios. |
| 30-09-2026 | Obligatorio en Brasil, Indonesia, Singapur y Tailandia para las tiendas participantes. |
| 2027 | Obligatorio en todo el mundo. |

Para la instalación directa y otras tiendas: *«won't apply to your app yet»*. Recomiendan prepararse antes de 2027.

Para el usuario habrá un **flujo avanzado**: se configura una vez, con una espera de un día. La instalación por ADB queda exenta. La página advierte de que, sin ese flujo, *«updates to unregistered apps will fail»*. Conviene decidir antes de 2027 si se registra Shiori.

## 6. Limitaciones

- No se puede saber desde aquí qué ve Play Protect en el teléfono del usuario ni forzar que «conozca» una versión.
- La comparación con Repisa es estática: los APK y el código. No hay un dispositivo para probar las dos.

## 7. Qué no se ha hecho, a propósito

- No se ha cambiado la firma, el paquete ni el certificado.
- No se ha desactivado R8, el modo seguro, las protecciones de ABI ni la validación de firmas.
- No se ha añadido nada para esquivar, ocultar o manipular Play Protect.
- No se ha quitado ningún permiso necesario.

## 7b. Decisión del usuario (cierre de M1.2)

El usuario ha decidido **no** hacer ahora la verificación de desarrollador. Por eso:

- no se ha creado ninguna cuenta de desarrollador ni iniciado ninguna verificación de identidad;
- no se ha pagado nada ni registrado ningún dispositivo;
- no se ha publicado Shiori en Google Play.

El aviso queda documentado como **limitación externa**, no como requisito de M2. Las hipótesis del §2
siguen sin confirmar: no se puede afirmar que Repisa evite el aviso por tener más usuarios ni por ningún
otro motivo concreto, porque Google no publica sus criterios.

## 8. Comprobación en el teléfono (al instalar la versión de M1.2)

1. Actualizar desde el aviso de Shiori, sin desinstalar. Anotar:
   - el texto exacto del aviso de Play Protect (si sale);
   - si ofrece «Enviar para analizar», «Instalar sin analizar» u otra cosa;
   - una captura, si es posible.
2. Si se envía a analizar: anotar si la siguiente actualización vuelve a pedirlo.
3. Mirar en Play Store → Play Protect si «Mejorar la detección de apps dañinas» está activado (solo mirar; decide el usuario).
4. Confirmar que, tras actualizar, se conservan la Biblioteca, el progreso, las descargas y las extensiones.

Con eso se podrá decir si el aviso es el de «app desconocida» y si cambia con menos publicaciones.
