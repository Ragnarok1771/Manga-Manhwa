# Segunda auditoría externa: Shiori v1.0.51

Documento de referencia permanente. La primera auditoría (v1.0.37) y el seguimiento de sus hallazgos
siguen en `docs/auditoria-v1.0.37.md`. Lo aprobado para más adelante está en `docs/hoja-de-ruta.md`.

## Resumen de la auditoría

- Paquete revisado: v1.0.51, commit declarado 5aaaf39. Se comprobaron las huellas SHA-256 del APK y
  del código, la documentación, el código fuente, el DEX compilado, los informes XML de pruebas, las
  advertencias de Lint y las 46 capturas automáticas.
- Valoración técnica cualitativa: de 6,9/10 (v1.0.37) a **7,9/10**. Se reconocen los avances en
  identidad propia, conservación de datos, MyAnimeList, copias, interfaz y pruebas.
- El auditor no ejecutó el APK en un Android ni recompiló el proyecto.
- **Autorizado solo la etapa A** (estabilidad). Las etapas B y C quedan en la hoja de ruta, sin
  empezar. El documento maestro tampoco se empieza todavía.

Niveles de verificación (los mismos que en la v1.0.37): **Implementado**, **Probado
automáticamente** (lógica pura), **Probado (simulado)** (Robolectric, servidores o fuentes falsas),
**Probado en emulador** (APK release en un Android emulado de la CI), **Verificado en dispositivo**
(lo confirma el usuario en su móvil) y **Pendiente de comprobación**.

## El cierre de la v1.0.51 (MangaMillion)

Informe del móvil (Android 16, SM-A536E, 8-12-2026 22:04, hilo «OkHttp Dispatcher»):

```
java.lang.LinkageError: Method java.lang.Object p2.decodeSerializableValue(...) overrides final method
in class kotlinx.serialization.encoding.AbstractDecoder (declaration of 'p2' appears in
/data/user/0/com.mangamanhwa.app/files/exts/eu.kanade.tachiyomi.extension.all.mangamillion.ext)
```

**Causa.** Las reglas de R8 decían `-keep,allowoptimization class kotlinx.serialization.** { public
protected *; }` (y lo mismo para el resto de bibliotecas compartidas). Con `allowoptimization`, R8
conserva los nombres pero puede **sellar** (`final`) clases y métodos que nadie hereda *dentro de
Shiori*. Las extensiones se cargan después, desde fuera, y sí heredan: la clase `p2` de MangaMillion
sobrescribe `AbstractDecoder.decodeSerializableValue`, que en el APK estaba sellado. Android no carga
una clase así y lanza `LinkageError`.

**Por qué cerró la app entera.** El error ocurrió dentro de un interceptor de la extensión, en un hilo
de OkHttp. `UncaughtExceptionInterceptor` (el primero de la cadena) solo convertía `Exception` en
`IOException`; un `LinkageError` es un `Error`, salió del hilo y el sistema cerró el proceso.

**Alcance en la v1.0.51** (comprobación nueva sobre el APK publicado): 2896 clases públicas y 18866
miembros de la API compartida, **2022 diferencias** con las bibliotecas originales: 1994 métodos
sellados, 23 clases selladas y 5 métodos que faltaban. Por bibliotecas: Jsoup 794,
androidx.preference 376, kotlinx.serialization 155, corrutinas 139, Kotlin 168, RxJava 185,
Injekt 41, OkHttp 80, Okio 39. Cualquier extensión que heredara de una de esas clases o sobrescribiera
uno de esos métodos fallaba igual. MangaMillion fue la primera en notarse porque se buscó con ella.

**Comiwa.** No hay informe de cierre de Comiwa. No se declara incompatible: con la v1.0.54 se verá su
estado real en Extensiones.

## Etapa A: qué se ha hecho

### A1. Reglas de R8 (`app/proguard-rules.pro`)

- Todas las bibliotecas que comparten las extensiones pasan de `-keep,allowoptimization` a `-keep`
  con `public protected *`: androidx.preference, Kotlin, corrutinas, kotlinx.serialization, OkHttp,
  Okio, Jsoup, RxJava, QuickJS, Injekt y zstd. La API de Mihon (`eu.kanade.tachiyomi.**`,
  `tachiyomi.core.**`, `mihon.core.**`) ya se conservaba entera.
- `-keep` sin `allowoptimization` impide sellar, quitar, cambiar la visibilidad o la firma de lo que
  conserva. Lo interno de esas bibliotecas (miembros privados) y **todo el código propio de Shiori**
  se siguen optimizando y reduciendo: no se ha desactivado la optimización en general.
- Coste: el APK crece unos 267 KB.

**Comprobación automática del ABI** (`scripts/abi_extensiones.py`, tarea Gradle
`comprobarApiExtensiones`, se ejecuta sola después de cada `assembleRelease`, también en la CI):

- Lee las clases originales de las bibliotecas (los mismos JAR que usa la compilación) y las de la API
  de Mihon compiladas, y el `classes*.dex` del APK release ya reducido.
- Para cada clase pública: que exista, que siga siendo pública, que no se haya vuelto `final`, que no
  cambie entre clase e interfaz ni su condición de abstracta.
- Para cada método y campo público o protegido, **por nombre y firma completa** (descriptor): que
  exista, que no pierda visibilidad, que no cambie entre estático y de instancia, que no se vuelva
  `final` (lo que impide sobrescribirlo) ni abstracto.
- Si encuentra una diferencia, **la compilación release falla** y deja el informe en
  `app/build/reports/api-extensiones/informe.txt` (la CI lo guarda como artefacto).
- Resultado: v1.0.51 → 2022 diferencias; con las reglas nuevas → **0 diferencias** (2896 clases,
  18866 miembros).

### A2. Prueba de regresión

**Extensión de prueba («sonda»)**, en `app/src/sonda/`: código Java compilado contra las bibliotecas
**originales** (como una extensión de verdad), convertido a DEX con `d8` y metido en el APK como
`assets/sonda/sonda.jar`. Se carga con el mismo cargador de clases que las extensiones. Comprueba:

| Prueba | Qué hace |
|---|---|
| kotlinx.serialization | Hereda `AbstractDecoder` y sobrescribe `decodeSerializableValue` (lo que rompió MangaMillion); decodifica con `Json` |
| Kotlin | Hereda `kotlin.collections.AbstractList` |
| Corrutinas | Hereda `CoroutineDispatcher` |
| OkHttp | Interceptor propio y `EventListener` heredado |
| Okio | Hereda `ForwardingSource` |
| Jsoup | Analiza HTML y recorre con un `NodeVisitor` propio |
| RxJava | Hereda `rx.Subscriber` |
| API de Mihon + Injekt | Hereda `HttpSource` (obtiene el cliente de red por Injekt) |
| androidx.preference | Hereda `EditTextPreference` |
| QuickJS | Evalúa `1 + 1` (si el móvil no puede cargar la biblioteca nativa, es un aviso, no un fallo) |
| Contención 2a | Carga una clase que hereda de otra que no existe en Shiori (`NoClassDefFoundError`): debe llegar como `IOException` |
| Contención 2b | Un interceptor que lanza `NoClassDefFoundError` dentro de OkHttp, en asíncrono: la petición falla con `IOException` y la app sigue |

Se ejecuta de tres formas:

1. **En el móvil**: Extensiones → «Motor de extensiones» → «Comprobar». Debe decir «SONDA: OK».
2. **En la CI, en un emulador Android 14** con el APK release firmado (trabajo «sonda» de
   `.github/workflows/android.yml`, script `.github/scripts/sonda-emulador.sh`): instala el APK, lanza
   `am start … --ez shiori.sonda true`, lee el resultado del registro del sistema y comprueba que la
   app sigue viva. El resultado queda como artefacto `sonda-v1.0.N`. Es la prueba instrumentada sobre
   el APK con R8.
   **Primera ejecución en el emulador** (CI de la rama, APK release con R8, Android 14): las 11
   pruebas de la API pasaron, también la de `AbstractDecoder` y QuickJS (1 + 1 = 2), y la contención
   en red (2b) también. Falló la 2a y destapó un caso real: en Android, cargar por nombre una clase
   que no puede enlazarse no lanza `NoClassDefFoundError` (como en el ordenador) sino
   `ClassNotFoundException` con el `NoClassDefFoundError` como excepción *suprimida*. Shiori lo
   trataba como un fallo normal. Ahora se buscan también las excepciones suprimidas
   (`linkageErrorIn`), y al cargar una extensión ese caso se toma como incompatibilidad. Prueba nueva:
   `ExtensionStabilityTest.androidStyleMissingClassIsContained`.

   **Segunda ejecución** (commit e00558b, el de la v1.0.54): **SONDA: OK (13 pruebas)**, las 11 de la
   API y las 2 de contención, y la app siguió abierta.
3. **En las pruebas en el ordenador** (`ExtensionStabilityTest.probeRunsCleanOnTheJvm`), contra las
   bibliotecas sin reducir (comprueba que la sonda está bien escrita; no sustituye a 1 y 2).

**Pruebas nuevas** (`app/src/test/.../ExtensionStabilityTest.kt`, 31):

- Clasificación: toda la familia `LinkageError` (`NoClassDefFoundError`, `VerifyError`,
  `IncompatibleClassChangeError`, `AbstractMethodError`, `NoSuchMethodError`, `NoSuchFieldError`,
  `ExceptionInInitializerError`, `UnsatisfiedLinkError`, envuelta en otra excepción o suprimida, como
  la entrega Android) es
  incompatibilidad binaria; el resto (inicialización, tiempo agotado, conexión, HTTP 403/429/5xx,
  búsqueda, capítulos) no.
- **Incompatibilidad real de la máquina virtual**: la prueba crea dos clases a mano (bytecode) — una
  «de Shiori» con un método `final` y una «de la extensión» que lo sobrescribe — y la carga: la JVM
  lanza el mismo tipo de error que Android en el móvil. Llega a quien llamó como `IOException` y el
  estado la deja desactivada. Control: sin `final`, la misma clase funciona.
- Clase que falta (la clase real `CargaRota` de la sonda con un cargador que no encuentra su padre):
  `NoClassDefFoundError` contenido.
- `guarded`: los errores de enlace salen como `IOException` con el motivo; la cancelación de corrutinas
  se propaga; `StackOverflowError` se convierte; un `OutOfMemoryError` solo se convierte si queda
  memoria libre de verdad (si no, sigue su curso); otros errores de la máquina virtual
  (`InternalError`) no se tocan; los fallos normales dan el mensaje amable de siempre.
- OkHttp: un interceptor que lanza `NoClassDefFoundError` hace fallar solo esa petición, en síncrono y
  en asíncrono, sin que ningún hilo muera con el error.
- Estado: bloqueo solo de esa versión; se vuelve a comprobar al cambiar la versión de la extensión o
  la de Shiori; 4 tiempos agotados suspenden 30 min pero nunca desactivan; 10 fallos de conexión
  tampoco; «Volver a comprobar» quita bloqueo y suspensión; el estado sobrevive a reiniciar; un
  archivo de estado dañado se ignora; el informe no lleva parámetros de URL, cookies, tokens ni
  correos.
- Atribución de errores: por la ruta del archivo de la extensión en el mensaje; por clases ofuscadas
  que solo cargó una extensión (si dos pueden serlo, no se acusa a ninguna); por el paquete; los
  errores de Shiori no se atribuyen a ninguna extensión.
- Modo seguro: se activa con 3 cierres en 15 min o 2 seguidos nada más abrir; no con cierres viejos o
  tardíos; reactivar una sola extensión; salir; todo sobrevive a reiniciar.

### A3. Contención de errores

| Frontera | Cómo se contiene |
|---|---|
| Inicialización (cargar la extensión) | `ExtensionManager.load`: `LinkageError` → incompatibilidad (desactivada sola); otra excepción → «Error de inicialización». Ya no se captura `Throwable`. Una extensión bloqueada o en pausa por el modo seguro **no ejecuta código** |
| Explorar y búsqueda | `ExtensionCatalog.guarded(BROWSE/SEARCH)`; los tiempos agotados de las búsquedas en muchas fuentes se anotan |
| Ficha (metadatos) | `guarded(DETAILS)` |
| Capítulos | `guarded(CHAPTERS)` |
| Páginas | `guarded(PAGES)` |
| Imágenes | `guarded(IMAGE)` en `ExtensionImageFetcher` (una portada rota no marca la extensión; una incompatibilidad sí) |
| Filtros | `guarded(FILTERS)`: si fallan, la fuente se usa sin filtros |
| Red e interceptores | `UncaughtExceptionInterceptor` (primero de la cadena del cliente compartido; las extensiones parten de él con `newBuilder()`) convierte también `LinkageError` y `StackOverflowError` en `IOException` |
| Lectura de los objetos de la extensión | Dentro de `guarded`; `attempt {}` en lugar de `runCatching` para no tragarse errores graves |
| Operaciones asíncronas | Último recurso en `CrashReporter`: un error en un hilo que **no es el principal**, atribuido a una extensión, y que es `Exception`, `LinkageError` o `StackOverflowError`, se anota y la app sigue. Nunca se contiene en el hilo principal ni un `OutOfMemoryError` u otro error de la máquina virtual |

- Cancelación: `CancellationException` se relanza siempre antes que cualquier otra cosa.
- `OutOfMemoryError`: solo se trata como recuperable si, soltada la respuesta, queda al menos una
  cuarta parte de la memoria de la app; si no, se deja pasar.
- Quedan `catch (Throwable)` solo en código adaptado de Mihon que no ejecuta extensiones (comprobar si
  hay WebView, cancelar una petición).

**Aislamiento en otro proceso (evaluado, no implementado).** Diseño posible: las extensiones se
ejecutarían en un proceso aparte (`android:process=":extensiones"`) con un servicio enlazado; Shiori
le pediría búsquedas, fichas, capítulos y páginas por Binder (AIDL) con datos serializados, y las
imágenes por `ParcelFileDescriptor`. Si ese proceso muere (por ejemplo, un fallo nativo en
`libquickjs.so`, que hoy cierra la app sin aviso), Shiori recibe `DeadObjectException`, anota la
extensión culpable y vuelve a arrancar el proceso. Limitaciones:

- Los filtros de Mihon son objetos vivos que la extensión espera recibir de vuelta: habría que
  convertirlos a una representación propia y reconstruirlos en el otro proceso.
- Los ajustes de cada extensión (`setupPreferenceScreen`) y el desbloqueo de Cloudflare con WebView
  necesitan interfaz: cookies y WebView por proceso (directorio de datos distinto) y sincronizarlas.
- Más memoria (un segundo Android Runtime, decenas de MB), más latencia por llamada y el límite de
  ~1 MB por transacción de Binder (listas de capítulos grandes en trozos).
- Mucha complejidad y riesgo de regresiones para el beneficio actual: los errores Java (como el de
  MangaMillion) ya se contienen en el propio proceso; lo que solo arreglaría el aislamiento son los
  fallos nativos y la memoria agotada de verdad.

Recomendación: no hacerlo ahora. Reconsiderarlo si aparecen cierres nativos o por memoria
atribuibles a extensiones (el modo seguro ya cubre que la app pueda abrirse en ese caso).

### A4. Estado de cada extensión (`data/extensions/ExtensionHealth.kt`)

- Estados: Operativa, Sin comprobar, Error temporal de conexión, Tiempo agotado, Error de búsqueda,
  Error de capítulos, Error de la fuente (ficha o páginas), Incompatibilidad binaria, Error de
  inicialización, Suspendida temporalmente, Desactivada por el usuario y En pausa (modo seguro).
- Se guarda en `files/extensiones-estado.json` (escritura atómica; no va en las copias).
- **Solo una incompatibilidad binaria confirmada** (un `LinkageError` de esa extensión) la desactiva
  sola. Nunca se desinstala ni se borra. Los tiempos agotados y fallos de conexión, tras 4 seguidos,
  la **suspenden 30 minutos solo en las búsquedas en muchas fuentes**; se puede seguir usando
  directamente, y cualquier respuesta correcta la vuelve a dejar operativa.
- Se vuelve a comprobar sola cuando cambia la versión de la extensión o la de Shiori.
- En Extensiones cada una muestra su estado y motivo; el menú tiene «Volver a comprobar» (o
  «Reactivar») y «Copiar informe».
- El informe lleva: nombre, paquete, versión, fuentes (sourceId), operación, excepción, traza (4000
  caracteres) y versión de Shiori. Se quitan parámetros de URL, cookies, cabeceras de autorización,
  tokens, contraseñas, claves y correos.

### A5. Modo seguro (`data/extensions/SafeMode.kt`)

- Si Shiori se cierra 3 veces en 15 minutos, o 2 veces seguidas en los primeros 30 segundos, la
  siguiente vez arranca **sin ejecutar ninguna extensión**.
- Biblioteca, progreso, descargas, ajustes y MyAnimeList no dependen de las extensiones: se conservan
  y se pueden usar (las obras de extensiones se ven con lo guardado; no se pueden actualizar).
- Al abrir aparece un aviso con el motivo y las extensiones sospechosas (las que el registro de
  cierres pudo atribuir), con «Ver extensiones» y «Salir del modo seguro». En Extensiones se puede
  reactivar cada una por separado.
- Limitación: un cierre nativo (dentro de una biblioteca `.so`) mata el proceso sin pasar por el
  registro de cierres; ese cierre no se cuenta ni se atribuye.

### A6. Advertencias de compatibilidad (Lint)

- **WebView**: las dos llamadas de inyección de JavaScript del desbloqueo de Cloudflare comprueban
  ahora `WebViewFeature.isFeatureSupported(JS_INJECTION_IN_FRAME_AND_WORLD)` en la misma condición;
  desaparecen los avisos `RequiresFeature`. Mismo comportamiento que antes.
- **`libquickjs.so` y páginas de 16 KB** (aviso `Aligned16KB`): la biblioteca de QuickJS 0.9.2 está
  alineada a 4 KB. En móviles con páginas de memoria de 16 KB (algunos con Android 15 o posterior) no
  se puede cargar. **No se cambia**: es la versión que esperan las extensiones (la misma de Mihon) y
  el proyecto original está archivado; cambiarla por otra podría romper su API. Ahora, si no carga, la
  extensión que la use queda anotada como incompatible con este móvil en vez de cerrar la app. El
  Galaxy A53 usa páginas de 4 KB.
- El resto de avisos (`UseKtx`, `ApplySharedPref` en MyAnimeList, `ObsoleteSdkInt`,
  `QueryPermissionsNeeded`, `ChromeOsAbiSupport`, `EmptySuperCall`) no afectan a la compatibilidad y
  no se tocan. No se ha cambiado ninguna dependencia.

## Estado de la etapa A

| # | Tarea | Estado |
|---|---|---|
| A1 | Reglas de R8 y comprobación del ABI | Implementado. Comprobación del ABI: 0 diferencias en la compilación release local y en la CI |
| A2 | Prueba de regresión | Probado automáticamente y simulado (31 pruebas nuevas). **Probado en emulador** (Android 14, APK release con R8): SONDA: OK (13 pruebas). **Verificado en dispositivo** (v1.0.54, Galaxy A53, Android 16): «Comprobar» el motor da SONDA: OK (13 pruebas) |
| A3 | Contención | Implementado y probado (simulado). **Verificado en dispositivo** (v1.0.54): con ~210 extensiones, MangaMillion y Comiwa activadas, buscar «86» ya no cierra la app. Aislamiento en otro proceso: evaluado, no implementado |
| A4 | Estado por extensión | Implementado y probado (simulado). **Verificado en dispositivo** (v1.0.54): se ven los estados con su motivo (error de búsqueda al cargar la lista, error de la fuente al leer la ficha, tiempo agotado al buscar…) y «Volver a comprobar» deja operativas a algunas. MangaMillion: operativa. Comiwa: «Error de la fuente» al leer la ficha (fallo de la web o de la extensión, no incompatibilidad). **Pendiente**: el informe de alguna extensión en «Incompatibilidad binaria», si la hay |
| A5 | Modo seguro | Implementado y probado (simulado). **Pendiente de comprobación**: no se puede provocar a propósito; no ha habido cierres con la v1.0.54 |
| A6 | Avisos de Lint | WebView corregido; QuickJS 16 KB documentado como limitación |

## Comprobación en el móvil (v1.0.54, 9-12-2026)

Lo que el usuario comprobó:

- SONDA: OK (13 pruebas) en «Motor de extensiones».
- Búsqueda de «86» en Explorar con MangaMillion y Comiwa activadas: **sin cierre**.
- Estados visibles en Extensiones, por ejemplo: «Error de búsqueda · al cargar la lista» (Aquellos que
  traducen scan, Bloom Scans, Infrafandub…), «Error de la fuente · al leer la ficha» (Comiwa),
  «Error de búsqueda · al cargar la ficha», «Tiempo agotado · al buscar» (House of Otaku, Ikigai
  Mangas). Varias pasan a «Operativa» con «Volver a comprobar»; otras siguen fallando.
- Biblioteca, lector, MyAnimeList y copias: sin cambios apreciables.

Cómo leer esos estados: son fallos de la web o de la extensión (web caída o cambiada, Cloudflare,
lentitud), no incompatibilidades. **No desactivan la extensión**; solo los tiempos agotados o fallos de
conexión, tras 4 seguidos, la apartan 30 minutos de las búsquedas en muchas fuentes. Solo
«Incompatibilidad binaria» la desactiva sola.

Observaciones que no son de la etapa A (ver la hoja de ruta):

- Con ~210 extensiones, Explorar tarda 15–20 s en cargar la primera pantalla (etapa B1–B3).
- Obras sin tipo (manga, manhwa, manhua), +18 que se cuelan con el botón apagado y cómics
  (etapas B4–B6).
- Propuestas nuevas, pendientes de aprobación: número de capítulos en las tarjetas de obras de
  extensiones; ocultar obras sin capítulos o sin portada; unir obras repetidas en una sola con la
  mejor versión y la posibilidad de elegir otra.

## Riesgos y limitaciones

- La comprobación del ABI cubre lo **público y protegido** de las bibliotecas compartidas. Si una
  extensión usa algo interno (privado o de paquete) de una biblioteca, R8 puede haberlo quitado; esa
  extensión ya era frágil con cualquier versión de la biblioteca. Se verá como incompatibilidad
  binaria, contenida.
- Una extensión compilada contra **otra versión** de una biblioteca (más nueva que la de Shiori)
  puede pedir métodos que no existen: también es un `LinkageError`, contenido y anotado.
- Una extensión que cree su propio `OkHttpClient` desde cero (sin partir del de Shiori) no tiene
  `UncaughtExceptionInterceptor`; queda el último recurso de `CrashReporter`.
- Fallos nativos y memoria agotada de verdad siguen pudiendo cerrar la app (ver «Aislamiento»); el
  modo seguro permite volver a abrirla.
- La atribución por clases cargadas falla si dos extensiones cargan clases con el mismo nombre
  ofuscado: entonces no se acusa a ninguna (el error se registra sin dueño).
- La sonda prueba una muestra representativa de la API, no cada clase; el resto lo cubre la
  comprobación del ABI.

## Qué comprobar en el móvil (v1.0.54)

1. Actualizar a la v1.0.54.
2. Extensiones → «Motor de extensiones» → «Comprobar»: debe terminar en «SONDA: OK (n pruebas)». Si
   dice FALLO, copiar el resultado y enviarlo.
3. Con MangaMillion y Comiwa instaladas y activadas, buscar «86» (y otra obra cualquiera) en Explorar:
   la app **no debe cerrarse**. Mirar en Extensiones el estado de las dos (Operativa, o el motivo).
4. Si alguna sale «Incompatibilidad binaria»: «Copiar informe» y enviarlo; probar «Volver a
   comprobar».
5. Si Shiori se cerrara varias veces seguidas, al abrir debe aparecer el aviso del modo seguro con la
   biblioteca intacta; probar a reactivar extensiones una a una.
6. Seguir usando la app con normalidad (biblioteca, lector, MyAnimeList, copias) para comprobar que
   nada más ha cambiado.
