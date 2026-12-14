# Privacidad y seguridad

- **Sin cuentas obligatorias**, sin anuncios ni analíticas.
- Tu biblioteca, progreso e historial se guardan **solo en el móvil** (y en las copias que hagas tú).
- **MyAnimeList** (opcional): se conecta en el navegador; Shiori nunca ve tu contraseña. La sesión se
  guarda cifrada con Android Keystore y **no entra en ninguna copia de seguridad**.
- **Consultas públicas**: para el estado de publicación se pregunta a MangaUpdates por el título de la
  obra, sin cuenta ni datos tuyos; se puede desactivar en Ajustes → Calendario y avisos.
- **Copias de seguridad**: nunca incluyen credenciales, tokens ni los archivos de las extensiones.
- **Extensiones**: solo las que instalas tú, firmadas con la llave de su repositorio (ver
  [extensiones y repositorios](extensiones-y-repositorios.md#seguridad-permisos-y-compatibilidad)).
- **Permisos de Shiori**: internet, notificaciones (opcional), instalar sus propias actualizaciones y
  tareas en segundo plano (revisión de capítulos, copias, descargas).
- **Actualizaciones de Shiori**: solo desde las publicaciones de GitHub, por conexión cifrada en todos los
  saltos (una redirección a una dirección sin cifrar detiene la descarga). Antes de instalar se comprueba
  que el archivo coincide con la huella SHA-256 que publica GitHub (si no la publica, se dice; si es
  ilegible, no se descarga), que es de Shiori, más nuevo y firmado con la misma clave que la instalada,
  también en Android 8 y 8.1. Si la firma no coincide no se instala nada y Shiori no propone desinstalar
  sin hacer antes una copia de seguridad. Si Google Play Protect pide analizar una versión
  nueva, es porque aún no la conoce: enviarla a analizar es decisión tuya.
