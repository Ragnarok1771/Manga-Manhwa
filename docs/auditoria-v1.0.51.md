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
- **Autorizado primero solo la etapa A** (estabilidad), entregada en la v1.0.54 y aprobada. Después se
  autorizó la **etapa B** (entregada en la v1.0.56, al final de este documento). La etapa C y el
  documento maestro no se empiezan todavía.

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

---

# Etapa B: rendimiento, búsqueda, formatos, +18, calidad y Biblioteca (v1.0.56)

Autorizada con «SHIORI — Aprobación de la etapa A y autorización de la etapa B». La etapa A queda
aprobada con sus limitaciones (modo seguro sin probar a mano, fallos nativos, memoria agotada real,
páginas de 16 KB de QuickJS, aislamiento en otro proceso no implementado). Se conservan la
comprobación del ABI, las reglas de R8, las pruebas de la release y la sonda. **La etapa C y el
documento maestro no se han empezado.**

## B1–B2. Motor de extensiones, carga diferida, cachés y concurrencia

**Causa de la lentitud (v1.0.54, ~210 extensiones, Explorar 15–20 s).** Al abrir la app,
`ExtensionManager.reloadAllLocked()` cargaba el código de **todas** las extensiones instaladas,
también las desactivadas (lectura del APK, cargador de clases y creación de cada fuente). Explorar se
cargaba dos veces (primero MangaDex, enseguida «Todas las fuentes»); sin búsqueda, «Todas las fuentes»
pedía las extensiones por grupos y esperaba a que terminara cada grupo (hasta 12 s) antes de enseñar
nada; las cachés del repositorio y del catálogo crecían sin límite.

**Cambios.**

- **Índice de extensiones** (`data/extensions/ExtensionIndex.kt`, `filesDir/extensiones-indice.json`):
  nombre, versión, firmas, clases, versión de la biblioteca, fuentes en español y si la extensión se
  declara +18. Vale solo para el mismo archivo (tamaño y fecha) y para una biblioteca compatible; la
  firma se vuelve a comparar con las llaves de confianza en cada arranque. Al abrir, las extensiones
  se listan desde el índice **sin ejecutar su código**.
- **Estados separados**: disponible (repositorio), instalada, activada, inicializada (su código ya se
  ejecutó en esta sesión) y bajo demanda. Extensiones → «Instaladas» dice «Cargadas en esta sesión: N de M activadas».
- **Inicialización bajo demanda** (`OnDemand`): una fuente se crea la primera vez que se le pide algo,
  como mucho 3 extensiones a la vez y una sola vez aunque la pidan varios. Si se desactiva o se bloquea
  mientras se crea, no queda guardada. **Una extensión desactivada nunca ejecuta código**; si nunca se
  cargó, solo se lee su archivo (nombre, versión y firma).
- Las extensiones que aún no están en el índice (la primera vez tras actualizar a esta versión, o
  instaladas a mano) se cargan una vez **después** de marcar la app como lista, sin retrasar el resto.
- **Cachés con límite** (LRU, `data/BoundedCache.kt`): obras 3000, capítulos 150 obras, legibilidad
  5000, Descubrir 40 páginas, fichas de extensiones 3000. Solo cachés en memoria: no toca biblioteca,
  progreso, historial ni descargas.
- **Explorar**: espera (como mucho 2,5 s) a saber qué extensiones hay y a los ajustes, y carga **una
  sola vez**; la pantalla aparece al momento y los resultados se van añadiendo según llegan (sin
  esperar a las lentas). Cada búsqueda nueva cancela la anterior y sus comprobaciones en segundo plano.
  La unión de resultados repetidos se hace fuera del hilo principal y la lista se actualiza como mucho
  cada pocos cientos de milisegundos.
- **Consultas a muchas fuentes** (`data/SourceFanout.kt`): concurrencia limitada (6; 8 en la
  exhaustiva), tiempo máximo por fuente y total, entrega progresiva y recuento: con resultados, sin
  resultados, con error, sin respuesta a tiempo y pendientes. **Que una fuente no responda no
  significa que no tenga la obra**, y así se dice en pantalla.
- Se mantienen las protecciones de la etapa A (contención, estado, suspensión temporal, modo seguro).

## B3. Modalidades de búsqueda y gestión de extensiones

- **Rápida** (proveedores principales), **Ampliada** (principales y secundarios; por defecto) y
  **Exhaustiva** (todas las activadas y compatibles). Rápida y Ampliada se eligen en Explorar o en
  Ajustes → Explorar y fuentes y se recuerdan. La exhaustiva **nunca se hace sola**: solo al pulsar
  «Buscar en todas (N)» tras una búsqueda, y vale solo para esa búsqueda. Al abrir Explorar sin
  búsqueda nunca se consultan todas.
- **Prioridades editables**: Ajustes → Explorar y fuentes → «Fuentes de búsqueda»: cada fuente como
  Principal, Secundaria, Normal o Excluida (con buscador); se guardan y van en las copias. Sin elegir
  ninguna, Rápida usa las 6 que mejor responden en la sesión y Ampliada las 20 mejores. Las excluidas
  no se consultan en ninguna modalidad (siguen instaladas y sus obras de la biblioteca no cambian).
- **Extensiones → Instaladas**: buscador por nombre, filtro por estado (Operativas, Suspendidas, Con
  errores, Deshabilitadas, Incompatibles, Pendientes) con su número, y «Activar / Desactivar las que se ven»
  con confirmación. Desactivar no borra biblioteca, referencias ni progreso.

## B4–B5. Formatos incompatibles y clasificación persistente

- Formatos: **Manga**, **Manhwa**, **Manhua**, **Formato incompatible** y **Sin clasificar**
  (`data/WorkFormat.kt`). Toda tarjeta de Explorar muestra su formato.
- Se decide con datos fiables, nunca por el nombre de la extensión ni por el idioma del título o del
  proveedor: el país de origen que da MangaDex; una etiqueta de tipo única de la fuente (manga,
  manhwa, manhua o su país); etiquetas de novela o de cómic occidental sin etiqueta de tipo →
  incompatible. «Webtoon» no implica Corea. Si no hay datos, «Sin clasificar» (nunca se inventa).
- Las obras de formato incompatible (cómic occidental, novela) **no se muestran** en Explorar ni en
  Descubrir/Inicio; las adaptaciones a manga, manhwa o manhua sí. El +18 no levanta esta restricción.
  Se mantiene el filtrado por español y español latino.
- **Persistencia**: la clasificación segura se guarda en la identidad de la obra (`works.format`, base
  de datos v11) si está en la biblioteca, y se conserva al cambiar de proveedor. En la ficha se puede
  **corregir a mano** (Automático, Manga, Manhwa, Manhua, Formato incompatible); la corrección manda
  sobre lo automático y se guarda para la obra y todas sus referencias (`format_overrides`).
- Los metadatos se piden de forma diferida (al verse la tarjeta o al abrir la ficha), con caché en la
  base de datos y concurrencia limitada; a MangaDex se le pregunta **una vez por obra**.
- Opción «Ocultar formato desconocido» (apagada por defecto).
- Nada se borra: ocultar es solo de Explorar/Descubrir.

## B6. Filtro +18

- Tres estados por obra (adulta, no adulta, desconocida). Tres modos: **Equilibrado** (por defecto:
  con el botón «+18» apagado se ocultan las adultas y se ven las desconocidas), **Estricto** (también
  se ocultan las desconocidas) y **+18 activado** (botón encendido, con la edad confirmada).
- **Corrección de la fuga de +18**: antes solo se preguntaba a MangaDex si la fuente no daba país o
  géneros; obras adultas sin etiqueta explícita se veían con el botón apagado. Ahora se pregunta una vez
  siempre que con las etiquetas no se sepa si es adulta o de qué formato es. Las extensiones que se
  declaran +18 en su APK (`tachiyomi.extension.nsfw`) cuentan como +18 enteras.
- Romance, ecchi, violencia o gore no bastan. Las portadas no se ocultan una a una. Biblioteca,
  Historial, Descargas y Lector siguen siendo excepción. Los destacados de Inicio, aptos para todos.
- Cambiar el botón o el modo vuelve a filtrar lo cargado **sin reordenar**; solo se vuelve a pedir a
  MangaDex (que filtra en su servidor) cuando se ve MangaDex o «Todas las fuentes».
- **Limitación**: si la fuente no da datos y la obra no está en MangaDex, no se puede saber. En modo
  equilibrado se muestra; en estricto se oculta hasta comprobarla.

## B7. Filtros de calidad y tarjetas uniformes

- Tarjetas: portada (o la de MangaDex si la de la fuente falla, o un marcador), título, formato,
  capítulos y proveedor(es).
- **Capítulos**: «N caps.» es lo que **informa el proveedor** (entradas en español; separar capítulos
  reales de avisos es de la etapa C). «Sin comprobar» si aún no se sabe; un error o tiempo agotado
  nunca se muestra como 0. El recuento se pide solo para las tarjetas que se ven (tras 1,2 s visibles),
  2 a la vez, con caché de 3 días (1 día si dio 0); nunca para todo Explorar a la vez.
- Filtros independientes (Ajustes → Explorar y fuentes → «Calidad de resultados»): ocultar sin portada
  confirmada; ocultar con **0 capítulos confirmados** (encendido por defecto); ocultar sin comprobar;
  ocultar formato desconocido. Se distingue confirmado / pendiente / error. Solo afectan a Explorar y
  Descubrir (en Descubrir, que viene de MangaDex y ya excluye las obras sin capítulos en español, se
  aplica el de portada).
- Con «Ocultar sin comprobar» o el modo estricto, las obras visibles se comprueban en segundo plano
  (como mucho 120 por búsqueda y pocas a la vez).

## B8. Visualización de Biblioteca

- Cuadrícula de 2, 3 o 4 columnas o lista; **3 columnas por defecto**. Ajustes → Biblioteca →
  Visualización y un botón rápido en la Biblioteca. Se guarda (reinicios, actualizaciones y copias).
  Con 3 o 4 columnas la tarjeta es compacta.

## Estado de la etapa B

| # | Tarea | Estado |
|---|---|---|
| B1–B2 | Índice, carga bajo demanda, cachés, concurrencia, Explorar progresivo | Implementado. Probado automáticamente y simulado (índice, `OnDemand`, cachés, `fanOut`, mezcla progresiva, migración). **Pendiente de comprobación** en el móvil con ~210 extensiones |
| B3 | Modalidades y gestión de extensiones | Implementado. Probado automáticamente (selección de fuentes por modalidad y prioridades, guardado). **Pendiente de comprobación** |
| B4–B5 | Formatos y clasificación persistente | Implementado. Probado automáticamente y simulado (clasificador, correcciones manuales, migración 10 → 11). **Pendiente de comprobación** |
| B6 | Filtro +18 | Implementado. Probado automáticamente (modos y filtros). **Pendiente de comprobación** |
| B7 | Calidad y tarjetas | Implementado. Probado automáticamente (filtros). **Pendiente de comprobación** (aspecto de las tarjetas) |
| B8 | Biblioteca 2/3/4 columnas y lista | Implementado. **Pendiente de comprobación** |
| B9 | Pruebas de rendimiento | Probado (simulado), ver abajo |

## B9. Rendimiento (simulado, orientativo)

`StageBPerformanceTest` (tiempo virtual, sin red): crear una extensión = 150 ms, MangaDex = 1,5 s;
de cada 10 fuentes, 7 rápidas, 2 lentas y 1 que no responde; 1 de cada 5 extensiones desactivada.
«Antes» reproduce el comportamiento de la v1.0.54. **Son cifras orientativas**, no medidas en un
móvil: dependen de la red, de las webs y del teléfono.

| Extensiones | Arranque antes (cargadas / ms) | Arranque después | 1.er resultado en Explorar antes → después (ms) | Explorar completo antes → después | Cargadas al abrir Explorar antes → después |
|---|---|---|---|---|---|
| 5 | 5 / 300 | 0 / 30 | 3993 → 509 | 3993 → 3873 | 5 → 4 |
| 10 | 10 / 450 | 0 / 30 | 10450 → 1184 | 10450 → 8030 | 10 → 8 |
| 25 | 25 / 1050 | 0 / 30 | 11050 → 1373 | 11050 → 9373 | 25 → 8 |
| 50 | 50 / 1950 | 0 / 30 | 5616 → 619 | 5616 → 3846 | 50 → 8 |
| 100 | 100 / 3750 | 0 / 30 | 9142 → 758 | 9142 → 5572 | 100 → 8 |
| 210 | 210 / 7950 | 0 / 30 | 12880 → 830 | 12880 → 5110 | 210 → 8 |

| Extensiones | Búsqueda antes: 1.er / total (ms) | Ampliada: 1.er / total | Exhaustiva: 1.er / total | Fuentes consultadas antes / ampliada / exhaustiva |
|---|---|---|---|---|
| 5 | 629 / 3993 | 509 / 3873 | 509 / 3873 | 4 / 4 / 4 |
| 10 | 1304 / 10450 | 1184 / 10030 | 1184 / 10030 | 8 / 8 / 8 |
| 25 | 2243 / 17494 | 1373 / 20494 | 1373 / 16924 | 20 / 20 / 20 |
| 50 | 2351 / 22069 | 619 / 11413 | 619 / 21067 | 40 / 20 / 40 |
| 100 | 4089 / 33154 | 758 / 12779 | 758 / 30845 | 80 / 20 / 80 |
| 210 | 8450 / 37950 | 830 / 15110 | 830 / 60030 | 168 / 20 / 168 |

Lectura: el arranque ya no ejecuta extensiones; el primer resultado llega mucho antes porque se
muestra según llega; la búsqueda ampliada consulta 20 fuentes en vez de todas. La exhaustiva consulta
todas con concurrencia limitada (8) y puede tardar hasta 60 s con muchas fuentes lentas; las que no
responden cuentan como «sin respuesta a tiempo», no como «sin resultados». Las consultas simultáneas
bajan de 9 a 7 al abrir Explorar. Con 25 fuentes la ampliada termina algo más tarde que antes (menos
consultas a la vez), pero el primer resultado llega antes.

Regresiones: la batería completa (162 pruebas, incluida la etapa A), Lint sin errores, la compilación
release con R8 y la comprobación del ABI (0 diferencias) pasan. En la CI (ejecución 56), la v1.0.56 compiló y la
sonda pasó en el emulador (Android 14, APK release): **Probado en emulador**.

## Riesgos y limitaciones de la etapa B

- **Primera apertura tras actualizar**: el índice aún no existe; las extensiones activadas se cargan
  una vez en segundo plano (como antes) y desde la siguiente apertura ya no.
- Una extensión que cree fuentes distintas según sus ajustes se actualiza en el índice al cargarla.
- Los recuentos de capítulos son **los que da el proveedor** (pueden incluir avisos o reseñas; la
  etapa C los separará).
- La clasificación +18 y de formato depende de los datos de las fuentes y de MangaDex; sin datos queda
  «desconocida» / «Sin clasificar».
- Las correcciones manuales de formato de obras que no están en la biblioteca no iban en las copias de
  seguridad (las de la biblioteca sí, en su identidad). **Corregido en la v1.0.58** (BC4).
- La exhaustiva puede tardar con muchas fuentes lentas; se puede cancelar escribiendo otra búsqueda.
- La medición es simulada; falta medir en el móvil.

## Qué comprobar en el móvil (v1.0.56)

1. Actualizar. La **primera** apertura puede tardar como antes (se crea el índice); cerrar y volver a
   abrir: Explorar debe aparecer al momento y llenarse en pocos segundos.
2. Extensiones → Instaladas: buscar por nombre, filtrar por estado, desactivar varias con «Desactivar
   las que se ven» (pide confirmar) y comprobar que la biblioteca no cambia. Ver «Cargadas en esta sesión: N de M activadas».
3. Explorar: buscar «86» en Ampliada y luego «Buscar en todas (N)»; mirar el recuento (con
   resultados, sin resultados, con error, sin respuesta, pendientes).
4. Ajustes → Explorar y fuentes → «Fuentes de búsqueda»: marcar 3–5 principales y probar Rápida.
5. Comprobar que no aparecen cómics occidentales ni novelas, que cada tarjeta muestra su formato y
   «N caps.» o «Sin comprobar», y corregir el formato de una obra en su ficha.
6. Con el botón +18 apagado, probar Equilibrado y Estricto (Ajustes → Explorar y fuentes).
7. Biblioteca: cambiar entre 2, 3, 4 columnas y lista con el botón rápido; cerrar y abrir la app.
8. Uso normal (lector, MyAnimeList, copias, descargas) sin cambios.

# Correcciones de cierre de la etapa B (v1.0.58)

Evaluación de la v1.0.56 en el móvil (9-12-2026): se aprueban provisionalmente el arranque, Explorar
instantáneo, los resultados progresivos, las modalidades, las prioridades de fuentes, el buscador y
los filtros de Extensiones, las columnas de Biblioteca y su guardado. Proveedores principales del
usuario: Leer Capítulo, ManhwaWeb y Mangas.in. Esta versión corrige lo que falló, en el orden pedido
(punto 11), sin empezar la etapa C ni el documento maestro.

## BC1. Falsos «0 capítulos» (Leer Capítulo) — crítico

**Causa real.** Shiori pedía a la vez la ficha y los capítulos de la misma obra (la tarjeta de
Explorar comprobaba sus datos y contaba sus capítulos; la ficha leía los detalles y los capítulos en
paralelo). Las extensiones nuevas (base `KeiSource` de keiyoushi) no admiten dos consultas a la vez de
la misma obra: la segunda falla con *«getMangaUpdate must not be called concurrently for same manga»*.
Leer Capítulo además solo admite una petición cada 3 s, así que la coincidencia era casi segura. El
fallo se mostraba como «La fuente no pudo leer los capítulos…» y al pulsar «Reintentar» (ya sin la
otra consulta) cargaba todo al momento. Ese mismo error se anotaba en el estado de la extensión
(«Error de la fuente» / «Error de capítulos»): es una de las causas de los «135 con errores».

**Corrección** (`ExtensionCatalog`): la ficha y los capítulos de una obra se piden de uno en uno (un
candado por obra, repartido en 64); si la fuente trae los capítulos con la ficha (misma página), se
guardan 2 minutos y no se vuelve a pedir; si la primera consulta falla (sin ser un tiempo agotado) o
llega vacía sin haber leído la ficha, se lee la ficha y se repite **una sola vez**. Un error o un
tiempo agotado nunca se guarda como «0» (`ChapterProbe`: Comprobando… / Error al consultar / Sin
respuesta); «0 capítulos» solo se confirma si una segunda consulta, 2 s después, también da 0. El
filtro «ocultar 0 capítulos» solo actúa con ceros confirmados. Además, la lista vacía de capítulos de
una extensión ya no se guarda en caché.

Pruebas (`StageBFixesTest`): ficha y capítulos a la vez con una fuente que falla si se solapan
(1 llamada, sin error); la primera consulta falla y la segunda va bien (30 capítulos, no 0); llega
vacía antes de leer la ficha y se repite (7); un tiempo agotado no se repite y es error, no 0; los
reintentos están limitados (≤ 3 llamadas).

## BC2. Estados de las extensiones y recuentos (207 frente a 68)

**Por qué 135 «con errores».** Se mezclaban: (1) los fallos del punto anterior (consultas solapadas);
(2) fallos de **una** operación (p. ej. buscar bien pero no leer una ficha) que marcaban toda la
extensión; (3) tiempos agotados de las búsquedas en muchas fuentes; (4) estados heredados de versiones
anteriores (al cambiar de versión ya se ponen en «Sin comprobar» con su nota). Ahora una extensión que
falla en una operación pero en otra respondió bien en los últimos 3 días queda **«Operativa con
fallos»** (dice en qué falla), cuenta como operativa y no se excluye. Nunca se borra ni se desactiva
sola ninguna extensión (solo una incompatibilidad binaria real la bloquea, como en la etapa A).

**Por qué 68 fuentes y no 207.** Son cosas distintas: 207 son **extensiones** instaladas y 68 eran
**fuentes** consultables. Se descontaban: las desactivadas, las incompatibles o que no cargan, las que
no traen fuentes en español, las de la otra variante de español, las +18 sin confirmar la edad, las
ocultas por el botón +18, las excluidas por el usuario, las suspendidas y —el error— las que habían
fallado dos veces en la sesión, que no volvían aunque se recuperaran. Ahora solo se saltan las
**suspendidas**; las que fallan van al final de la cola y vuelven en cuanto responden (o se vuelven a
comprobar), sin reiniciar la app. Explorar tiene «¿Qué fuentes?»: explica el recuento con los mismos
números (extensiones, utilizables, desactivadas, incompatibles, sin español, +18, por idioma, ocultas
por +18, excluidas, marcadas como de formato incompatible, suspendidas, elegibles y cuántas de ellas aún
sin cargar —que sí se consultan—). MangaDex se consulta aparte y no está en esos números. El recuento
durante una búsqueda dice «N fuentes (N−1 de extensiones + MangaDex)».

## BC3. Comprobación colectiva de extensiones

Extensiones → Instaladas: «Comprobar las que se ven (n)» y «Comprobar todas (n)». Cola de 4 a la vez,
en segundo plano (se puede seguir usando la app), con progreso: comprobadas, recuperadas, operativas y
las que siguen fallando; se puede cancelar. Nunca toca ni reactiva las desactivadas por el usuario ni levanta un
bloqueo por incompatibilidad sin comprobarla. Las recuperadas vuelven a las modalidades de búsqueda al
momento, respetando suspensiones, prioridades y exclusiones.

## BC4. Formatos incompatibles y filtro +18

**Por qué seguían saliendo cómics.** Tras desinstalar Comics Kingdom y Comics Fury, sus obras ya no
salen (se comprobó que la desinstalación limpia el índice). Los que siguen vienen de otras fuentes que
no etiquetan el formato: esas obras quedan «Sin clasificar» y el modo por defecto las muestra.
Shiori no excluye una fuente solo por su nombre. Ahora:

- Fuentes de búsqueda tiene dos marcas nuevas: **Formato incompatible** (la fuente solo publica cómics
  occidentales o novelas: no se consulta) y **Mixta** (mezcla formatos: se consulta y sus obras se
  filtran una a una).
- Explorar **propone** marcarlas (nunca lo hace solo) cuando una fuente no tiene ninguna obra compatible
  entre los resultados y, o su nombre lo sugiere (cómic, novela), o tiene al menos 5 obras clasificadas
  como incompatibles. Botones: «Formato incompatible», «Son mixtas», «Ahora no». Al marcarla, sus
  obras desaparecen sin repetir la búsqueda.
- Las correcciones manuales de formato van ahora **en las copias de seguridad** (también las de obras
  que no están en la biblioteca); al restaurar, las del móvil mandan. Las copias antiguas se siguen
  leyendo. No se borra ningún dato personal ni referencia histórica.
- «Ocultar formato desconocido» (filtro de calidad) sigue disponible para quien no quiera ver nada sin
  clasificar.

**+18.** Lo que se veía un instante: con el modo Equilibrado, una obra de extensión aún sin comprobar se
mostraba y desaparecía al llegar su clasificación. Ahora su portada sale **difuminada** mientras se
comprueba (en Android 11 o anterior, sin portada) y, al llegar la clasificación, se oculta (+18) o se
muestra con normalidad; si la comprobación no se puede hacer, queda como desconocida. El modo Estricto
ya ocultaba las no clasificadas. Se añaden las etiquetas coreanas «19+», «+19» y «R-19». Romance,
ecchi, violencia o gore no son +18 por sí solos; la ausencia de etiquetas no prueba que no lo sea.
Biblioteca, Historial, Descargas y el lector no se filtran. El +18 nunca deja pasar formatos
incompatibles.

## BC5. Lector vertical: saltos y zonas negras

**Causa.** Cada página reservaba 520 dp mientras cargaba y luego tomaba su alto real; al subir rápido,
las páginas liberadas volvían a cargar con 520 dp y el contenido saltaba («teletransporte»), con zonas
negras mientras tanto. Además había fundido (crossfade) en cada imagen.

**Corrección** (`ui/reader/VerticalPage.kt`): el alto de cada página se mide al cargarla y se guarda
(por capítulo); aunque su imagen se libere al salir de la pantalla, su hueco conserva el alto exacto,
así la posición no cambia al volver. Sin fundido. No se guardan todas las imágenes en memoria (solo las
que se ven y las cercanas; las demás, en la caché de disco, también sin conexión).

## BC6. Calidad de las primeras imágenes

**Causa probable.** Coil limita las imágenes a 4096 px por lado: una tira larga (p. ej. 720 × 10 000)
se reducía a ~295 px de ancho y se veía borrosa a pantalla completa; las páginas normales no se
reducían (por eso unas se veían mal y otras en HD). **Corrección:** se decodifica al ancho de la
pantalla (sin ampliar nunca) y hasta 16 384 px de alto; las tiras más altas que 4096 px se dibujan en
trozos (caben como textura en cualquier móvil). Lector → menú → **«Calidad de esta página»**: fuente
(y su web), capítulo, página, tamaño original, tamaño mostrado, trozos y de dónde se cargó (red,
disco, memoria), y si la limitación es de la fuente («la entrega con poca resolución») o de Shiori
(«la redujo por memoria»). Sin direcciones completas ni datos personales. Si la fuente entrega poca
resolución, no se puede mejorar sin inventar detalle.

## BC7. Explorar: posición y portadas

- La posición de la lista vive en el ViewModel: al volver de una ficha se sigue en el mismo sitio, con
  la misma búsqueda, filtros, modalidad, resultados, portadas y clasificaciones (no se repite la
  búsqueda). Una búsqueda o un filtro nuevos empiezan arriba.
- Si el usuario ya bajó, lo que llega después no reordena lo que ve: lo nuevo se añade al final
  (arriba del todo se sigue ordenando por relevancia).
- Portadas: si el listado de la fuente no trae portada, se pide la ficha de las tarjetas que se quedan
  a la vista (2 a la vez, una vez por obra y sesión); también se aprovecha la ficha leída al comprobar
  la obra. Se distingue «buscando portada» (indicador de carga) de «sin portada» (marcador). El filtro
  «ocultar sin portada» no oculta una obra mientras su portada se está buscando.

## BC8. Tarjetas de Biblioteca (punto 13)

Todas las tarjetas tienen la misma estructura: portada con el mismo alto en todas las columnas (antes,
si el ancho no se repartía exacto, una columna tenía un píxel más), título siempre en dos líneas de
alto, progreso siempre en las mismas líneas (1 con 2 columnas, 2 con 3 y 4), y el botón y el selector
de estado debajo. Así «Continuar / Empezar» y los selectores quedan a la misma altura en cada fila,
con títulos cortos o largos, sin empezar, a medias o leídas, y con letra grande; los datos que llegan
tarde no cambian el tamaño. Con 4 columnas el botón va sin la flecha y un punto más pequeño para que
«Continuar» se lea entero. La vista de lista no cambia (no tenía el problema).

Prueba `LibraryCardsLayoutTest` (Robolectric, gráficos nativos): 2, 3 y 4 columnas con letra 100 % y
130 % y pantalla estrecha; comprueba que botones y selectores están a la misma altura en cada fila y
que «Continuar» no se corta. Capturas comparativas antes/después adjuntas en la entrega.

## Estado de las correcciones de cierre

| # | Corrección | Estado |
|---|---|---|
| BC1 | Falsos 0 capítulos | Implementado. Probado automáticamente (fuente simulada que no admite consultas solapadas). **Pendiente de comprobación** con Leer Capítulo |
| BC2 | Estados y recuentos | Implementado. Probado automáticamente (desglose de fuentes, «con fallos»). **Pendiente de comprobación** |
| BC3 | Comprobación colectiva | Implementado. **Pendiente de comprobación** |
| BC4 | Formatos y +18 | Implementado. Probado automáticamente (marcas de fuente, propuestas, copias, +18 antes y después de clasificar). **Pendiente de comprobación** |
| BC5 | Saltos del lector | Implementado. Probado automáticamente (alto reservado, trozos). **Pendiente de comprobación** en el móvil (scroll rápido) |
| BC6 | Calidad de imagen | Implementado. Probado automáticamente (diagnóstico). **Pendiente de comprobación** con las páginas afectadas |
| BC7 | Posición y portadas de Explorar | Implementado. Probado automáticamente (orden estable, estados de portada). **Pendiente de comprobación** |
| BC8 | Tarjetas de Biblioteca | Implementado. Probado (simulado): Robolectric con capturas. **Pendiente de comprobación** en el móvil |

Regresiones: la batería completa (189 pruebas), Lint sin errores, la compilación release con R8 y la
comprobación del ABI pasan en local. En la CI (ejecución 58), la v1.0.58 compiló y la sonda pasó en el
emulador (Android 14, APK release): **Probado en emulador** (arranque y navegación básica; las
correcciones concretas siguen **pendientes de comprobación** en el móvil).

Rendimiento: no se ha vuelto a medir; la prueba `StageBPerformanceTest` sigue pasando con las mismas
condiciones. Comparar tiempos de búsqueda solo tiene sentido con escenarios equivalentes (mismo número
de fuentes consultadas): pasar de consultar 168 a 20 fuentes no es una mejora del motor.

## Qué comprobar en el móvil (v1.0.58)

1. Leer Capítulo: abrir varias fichas desde Explorar; no debe aparecer «no pudo leer los capítulos»
   seguido de un «Reintentar» que funciona. Las tarjetas dicen «N caps.», «Comprobando…», «Error al
   consultar» o «Sin respuesta», nunca «0» por un error.
2. Extensiones → «Comprobar todas»: ver el progreso y cuántas se recuperan; las que buscan pero fallan
   en algo salen como «Operativa con fallos».
3. Explorar → «¿Qué fuentes?»: los números deben cuadrar con Extensiones.
4. Cómics: si Explorar propone marcar alguna fuente, revisar y elegir; comprobar que sus obras salen.
5. +18 apagado: no debe verse ninguna portada adulta, ni un instante (las pendientes salen difuminadas).
6. Lector vertical: subir y bajar rápido en un capítulo largo; no debe saltar ni quedar en negro.
   En una página borrosa, menú → «Calidad de esta página».
7. Explorar: bajar, abrir una ficha y volver: mismo sitio. Las portadas que faltaban deben aparecer.
8. Biblioteca en 2, 3 y 4 columnas: botones y selectores alineados.

# Etapa B.1 (v1.0.60)

Evaluación de la v1.0.58 (9-12-2026): se aprueban los objetivos principales de la etapa B y se
autoriza la etapa B.1. Por decisión del usuario se **adelantan a la B.1** el orden de capítulos, el
botón para localizar el capítulo actual, el selector de capítulos dentro del lector y el rediseño de
Descargas (estaban en «Aprobado para fases posteriores»). No se empieza la etapa C ni el documento
maestro; tampoco la agrupación de duplicados, la comparación narrativa entre proveedores ni la
recuperación de páginas desde otro proveedor (aprobada para la etapa C).

Orden seguido (punto 15): lector → actualización de Biblioteca → progreso sin conexión → reintento de
páginas → orden y localizar → selector del lector → Descargas → formatos → etiquetas → imágenes largas
→ pruebas → documentación → publicación.

Base de datos v12: una sola migración que **solo añade** una columna (`pageOffset`, la posición
dentro de la página, 0 por defecto). No borra ni transforma nada; la copia previa a la actualización
de la base de datos se sigue haciendo como siempre.

## B1-1. Restaurar la posición del lector — crítico

**Fallo**: al cambiar de app, bloquear el móvil o volver tras un rato, el lector volvía al capítulo con
el que se había abierto o a la página anterior.

**Causa**: cuando Android cierra la app en segundo plano y la vuelve a abrir, recrea la pantalla del
lector con su argumento de navegación (el capítulo con el que se abrió, no el que se estaba leyendo).
Además, al abrir un capítulo se volvía a guardar el progreso del capítulo anterior después del nuevo, y
en el modo vertical no se guardaba la posición dentro de la página.

**Cambio**: el lector guarda capítulo, página y posición dentro de la página en el estado que Android
conserva aunque cierre la app (`SavedStateHandle`, solo memoria) y, al volver, abre eso en vez del
argumento de navegación. En la base de datos se guarda con la escritura agrupada de siempre (1,5 s
tras dejar de pasar páginas, y al salir), ahora con la posición dentro de la página. Abrir un
capítulo guarda primero su posición, así que el anterior ya no la pisa. Se pueden seguir abriendo
capítulos anteriores a mano. Al releer un capítulo ya leído se vuelve a donde se dejó la relectura, y
«Continuar» no salta al siguiente mientras se relee; la relectura nunca desmarca lo leído ni baja el
progreso de MyAnimeList.

Un capítulo **no se da por leído** solo por abrirlo ni por llevarlo al final de golpe: hace falta haber
estado leyéndolo un tiempo mínimo (0,7 s por página, entre 5 y 30 s; solo cuenta con la pantalla
delante). Si se llega al final antes, se guarda la posición y se marca como leído en cuanto se cumple
ese tiempo en la última página. Última posición, capítulos leídos e historial siguen separados.

**Pruebas** (`ReaderRestoreTest`): reapertura tras cerrarse la app (se reconstruye el lector con el
estado que guardaría Android), navegación nueva, posición guardada y reutilizada, saltar al final no
lo marca, tiempo mínimo, lo leído sigue leído al releer, relectura a medias. `OfflineProgressTest`:
lectura sin conexión.

## B1-2. Actualizar la Biblioteca a mano — crítico

**Fallo**: al deslizar para actualizar, la rueda podía quedarse girando sin fin.

**Causa**: la rueda dependía de una revisión secuencial de toda la biblioteca sin límite de tiempo, con
peticiones de red bloqueantes que no atendían la cancelación; una fuente colgada bloqueaba el resto.
Inicio, el aviso en segundo plano y el deslizamiento podían lanzar revisiones repetidas a la vez.

**Cambio**: una sola revisión compartida (si ya hay una en marcha, el resto espera a esa), con aviso de
progreso («Buscando capítulos nuevos · N de M obras») y botón **Cancelar**. Cada obra tiene un tiempo
máximo (45 s) y la revisión entera otro (10 min); una obra que no responde se apunta como fallida y se
sigue. Por fuente: las obras de una misma web van de una en una con una pausa, y como mucho 4 fuentes a
la vez; no se consulta ninguna otra extensión instalada. Siempre termina con un mensaje (sin novedades,
N obras con capítulos nuevos, cuántas no respondieron, cancelada o tiempo agotado). Sin conexión avisa y
no toca los datos guardados. La Biblioteca no cambia de posición. Lo ya revisado se guarda aunque se
cancele.

**Pruebas** (`LibraryUpdateTest`): fuente colgada, dos peticiones a la vez que comparten una revisión,
cancelación, tiempo total agotado, el estado y lo marcado durante la revisión se conservan, biblioteca
vacía.

## B1-3. Progreso sin conexión y compartido entre Biblioteca y Descargas

Lo leído sin conexión en un capítulo descargado mueve el progreso, el historial y «Continuar» de la
misma obra en Biblioteca y Descargas (misma identidad), y MyAnimeList lo recibe en la siguiente
sincronización con conexión, como cualquier otro cambio. Sin conexión, la ficha muestra los capítulos descargados de cualquier
fuente de la obra.

**Pruebas** (`OfflineProgressTest`): lectura sin red de una descarga, lista de capítulos sin red,
progreso para MyAnimeList.

## B1-4. Reintentar páginas

**Fallo**: «Reintentar» en una página que no cargaba no hacía nada visible y la página seguía fallando.

**Causa probable**: el cargador de imágenes de las extensiones leía siempre la copia guardada en la
caché, también al reintentar, y guardaba como imagen lo que llegaba aunque fuera una página de error
(HTML); el reintento volvía a leer la misma copia rota.

**Cambio**: cada toque es una operación real con estado visible («Reintentando…», «Volviendo a consultar
el capítulo…», «Cargando…») y el motivo en español (sin conexión, tiempo agotado, la imagen ya no está en
esa dirección, acceso denegado, error del servidor, no es una imagen, imagen dañada…). El primer intento
vuelve a pedir la imagen sin usar la caché; desde el segundo (o antes si el fallo apunta a una dirección
caducada) se vuelve a pedir a la fuente la lista de páginas del capítulo (como mucho una vez cada 20 s)
y se cambia solo la dirección de esa página. Nunca se reintenta solo: no hay bucles. La posición de
lectura no se mueve. Lo que no es una imagen ya no se guarda en la caché. El diagnóstico de la página
incluye proveedor, capítulo, página, tipo de error y reintentos, sin direcciones completas ni datos de
acceso. Las páginas descargadas no consultan la red.

**Pruebas** (`ReaderRestoreTest`): el reintento escala y no se repite solo; los errores se explican.

## B1-5. Ordenar capítulos y localizar el actual (adelantado)

En la cabecera de capítulos de **todas** las fichas: botón de orden (del 1 al último / del último al 1,
recordado por obra) y botón para **ir al capítulo actual**, que desplaza la lista sin abrir el lector, lo
centra y lo resalta un momento. Va al capítulo a medias; si el último leído está terminado, al
siguiente; si no está en la lista (por ejemplo, con «Solo descargados»), lo dice. Lo leído en otra
fuente o en MyAnimeList cuenta por número. «Continuar leyendo» sigue aparte. El orden es numérico y
admite decimales (5.5), especiales sin número (al final), capítulos partidos y volúmenes.

**Pruebas** (`ChapterOrderTest`, `B1ScreensTest`).

## B1-6. Selector de capítulos en el lector (adelantado)

Botón «Capítulos» en los controles del lector: lista con el actual resaltado, búsqueda por número
(«10», «cap 10,5») o por nombre, marcas de leído y descargado, y sin conexión los no descargados salen
atenuados como «No disponible sin conexión». Se mantienen «Anterior» y «Siguiente». Cambiar de
capítulo guarda antes la posición.

**Pruebas** (`ChapterOrderTest`, `B1ScreensTest`: con y sin conexión, búsqueda, elegir).

## B1-7. Rediseño de Descargas (adelantado)

Sin desplegable: lista por defecto y cuadrícula de 2, 3 o 4 columnas, independiente de la Biblioteca.
Cada obra muestra portada, título, formato, capítulos descargados, progreso y tamaño. Pulsarla abre la
**misma ficha** de la obra: sin conexión, solo con lo descargado; con conexión, empieza con «Solo
descargados» y el filtro se quita para ver y descargar el resto. La ficha conserva Continuar, orden,
localizar, estado, información y borrar uno o todos (con confirmación). Borrar descargas **nunca** borra
progreso, historial, vínculos ni la obra de la Biblioteca. Sin conexión, si «Continuar» apunta a un
capítulo no descargado, se avisa y se muestran los descargados.

**Pruebas** (`DownloadsRedesignTest`): vista independiente, tocar abre la ficha, 2/3/4 columnas con
capturas, texto de progreso, ficha con solo lo descargado en el orden elegido, Continuar sin conexión,
borrar conserva progreso, historial y Biblioteca.

## B1-8. Formatos incompatibles

Se refuerza la clasificación por las **etiquetas explícitas** de cada obra: novelas («Novela ligera
(LN)», «Web Novel», «Tipo: Novela», «Novela coreana», «Korean Novel»…) y cómics occidentales («Cómic
occidental», «Novela gráfica», «OEL manga», «Global manga»…). Se mantienen las adaptaciones ilustradas:
si la obra dice su tipo (Manhwa, «Tipo: Manhua», «Cómic coreano») o lleva un formato de cómic (Webtoon,
a color) junto a «Novela», no se excluye; «Adaptación de novela», «Basado en una novela» o «Visual
novel» no son novelas. Nunca por el nombre de la extensión, el idioma, la portada ni el país solo
(«Western» sigue siendo un género). Las fuentes mixtas se filtran obra a obra; «Ocultar formato
desconocido» sigue igual. No se borra nada del usuario. La clasificación no es perfecta: lo que la
fuente no indica queda «Sin clasificar».

**Pruebas** (`B1FormatsTest`).

## B1-9. Contenido +18

Se mantiene el modo Equilibrado (por defecto) y el Estricto. Comprobado que el difuminado provisional
de las portadas solo dura mientras se comprueba la obra: en cuanto se consulta (aunque siga siendo
desconocida) o la consulta falla, se ve con normalidad en el modo Equilibrado; el Estricto oculta las
desconocidas. Sin clasificar por romance, ecchi ni gore; +18 no permite formatos incompatibles; sin
consultas masivas (una consulta por obra, solo de las que se ven).

**Pruebas** (`B1FormatsTest`).

## B1-10. Etiquetas de las tarjetas de Biblioteca

**Fallo**: con 4 columnas, «SIN FUENTE» o «NUEVO · 3» se cortaban en la portada.

**Cambio**: las etiquetas se adaptan al ancho: tamaño normal con 2 columnas, compacto con 3 y pequeño
con 4. Con 4 columnas, «NUEVO · 12» pasa a «+12» y «Sin fuente» a un icono (con su descripción para
TalkBack). Si aun así no cabe (pantalla estrecha o letra grande del sistema), la letra se reduce en
vez de cortarse. No cambia la alineación aprobada de las tarjetas.

**Pruebas** (`LibraryCardsLayoutTest`): 2, 3 y 4 columnas, letra 100 %, 130 % y 200 %, pantalla
estrecha (320 dp); comprueba que ninguna etiqueta se sale de su tarjeta ni se corta su texto.

## B1-11. Imágenes de más de 16 384 px de alto

**Antes**: la tira se decodificaba de una vez con el alto limitado a 16 384 px, así que una de 720×24 000
se veía a 491 px de ancho.

**Cambio**: si una tira, ajustada al ancho de la pantalla, pasa de 16 384 px, se decodifica **por
partes** (`BitmapRegionDecoder`) directamente en los trozos de 4096 px que ya usaba el lector, con el
**mismo límite de memoria** de antes (ancho de pantalla × 16 384 píxeles por página). Si cabe, no se
reduce nada; si no, se reduce lo justo y en proporción (720×30 000 en una pantalla de 1080: 652 px de
ancho en vez de 393). Nunca se amplía. Si el formato no lo admite (GIF) o falla, se usa la imagen de
una vez como antes. Al desplazarse rápido se deja de decodificar entre trozos. El diagnóstico de
calidad dice si se decodificó por partes y si se redujo.

**Pruebas** (`LongImageTest`): cuándo hace falta, cálculo de tamaños y memoria, decodificación real
por partes de una tira de 300×20 000 con los colores en su sitio, archivo que no es imagen, diagnóstico.

## Estado de la etapa B.1

| # | Punto | Estado |
|---|---|---|
| B1-1 | Restaurar el lector | Implementado. Probado automáticamente (recreación y cierre de la app simulados). **Pendiente de comprobación** en el móvil |
| B1-2 | Actualizar la Biblioteca | Implementado. Probado automáticamente (fuente colgada, cancelación, tiempos). **Pendiente de comprobación** |
| B1-3 | Progreso sin conexión | Implementado. Probado automáticamente. **Pendiente de comprobación** (modo avión) |
| B1-4 | Reintentar páginas | Implementado. Probado automáticamente. **Pendiente de comprobación** con una página que falle de verdad |
| B1-5 | Orden y localizar | Implementado. Probado automáticamente y Probado (simulado): capturas. **Pendiente de comprobación** |
| B1-6 | Selector del lector | Implementado. Probado (simulado): capturas y toques. **Pendiente de comprobación** |
| B1-7 | Descargas | Implementado. Probado automáticamente y Probado (simulado): capturas. **Pendiente de comprobación** |
| B1-8 | Formatos | Implementado. Probado automáticamente. **Pendiente de comprobación** con las fuentes del usuario |
| B1-9 | +18 | Comprobado el comportamiento. Probado automáticamente. **Pendiente de comprobación** |
| B1-10 | Etiquetas | Implementado. Probado (simulado): Robolectric con capturas. **Pendiente de comprobación** |
| B1-11 | Imágenes largas | Implementado. Probado automáticamente (decodificación real en Robolectric). **Pendiente de comprobación** con una tira muy larga |

Regresiones: la batería completa (250 pruebas; 1 omitida, la que usa la API real de MangaDex), Lint
sin errores y la compilación release con R8 (con la comprobación del ABI de extensiones) pasan en
local. En la CI (ejecución 60), la v1.0.60 compiló y la sonda pasó en el emulador (Android 14, APK
release): **Probado en emulador** (arranque y navegación básica). Ninguno de los puntos está todavía
**Verificado en dispositivo**.

## Riesgos y limitaciones de la etapa B.1

- Si Android cierra la app justo en el segundo y medio tras pasar de página, la última página puede no
  estar en la base de datos (sí en el estado que conserva Android al volver desde Recientes). Cerrar la
  app a la fuerza desde Ajustes borra ese estado: entonces se vuelve a lo último guardado.
- Un capítulo leído muy deprisa (menos de 0,7 s por página) no cuenta como leído hasta quedarse en la
  última página el tiempo que falte; se puede marcar a mano en la ficha.
- La actualización de Biblioteca sigue dependiendo de las fuentes: las que no responden en 45 s se
  cuentan como «sin respuesta» y se reintentan en la siguiente revisión.
- Reintentar no puede arreglar una página que la fuente ya no tiene; lo dice. La recuperación desde
  otro proveedor es de la etapa C.
- La clasificación de formatos depende de lo que diga cada fuente; lo que no indica queda «Sin
  clasificar».
- Las tiras enormes (más de ancho de pantalla × 16 384 píxeles) se siguen reduciendo, ahora mucho
  menos. En el modo de páginas (no vertical) las imágenes largas se cargan como antes.
- La primera vez que se carga una tira muy larga desde la red se decodifica dos veces (de una vez y por
  partes); las siguientes, desde el disco, solo por partes.

## Qué comprobar en el móvil (v1.0.60)

1. Lector: leer a mitad de un capítulo, cambiar de app, bloquear, esperar varios minutos y volver:
   mismo capítulo, misma página y misma altura dentro de la página. Lo mismo tras cerrar Shiori desde
   Recientes y volver a abrirla. Pasar al capítulo siguiente y volver: se recuerda.
2. Llevar un capítulo nuevo al final de golpe y salir: no debe salir como leído.
3. Biblioteca: deslizar para actualizar; ver «Buscando capítulos nuevos · N de M», probar
   «Cancelar» y comprobar que siempre termina con un mensaje. En modo avión: aviso y nada cambia.
4. Leer sin conexión un capítulo descargado y ver el progreso en Biblioteca y en Descargas; al volver la
   conexión, en MyAnimeList.
5. Una página que no cargue: «Reintentar» muestra lo que hace y el motivo; menú → diagnóstico.
6. Ficha: botón de orden (se recuerda al volver) y botón de ir al capítulo actual.
7. Lector: botón «Capítulos», buscar un número, ver los descargados; en modo avión, los no
   descargados atenuados.
8. Descargas: lista y cuadrículas; tocar una obra abre su ficha con «Solo descargados»; borrar un
   capítulo o todos no quita el progreso ni la obra de la Biblioteca.
9. Explorar: novelas y cómics occidentales no deben salir; las adaptaciones a manhwa sí.
10. Biblioteca en 4 columnas: «NUEVO», «+N» y el icono de sin fuente se ven enteros.
11. Una tira muy larga: menú → «Calidad de esta página» debe decir «decodificada por partes».

# Etapa C (v1.0.62)

Aprobación de la etapa B.1 (v1.0.60) y autorización de la etapa C (9-12-2026), en el orden
C.0 → C.1 → C.2 → C.3 → C.4. No se empieza el documento maestro. Al terminar la etapa C se detiene el
desarrollo para las pruebas en el móvil y la tercera auditoría externa.

Base de datos v13 y v14: dos migraciones que **solo añaden** (la columna `proposedMalId` y la tabla
`provider_coverage`). Ninguna borra ni transforma datos; la copia protegida previa a la migración se
sigue haciendo. Todas las migraciones están ahora en una sola lista (`AppDatabase.ALL_MIGRATIONS`),
que usan la app y la recuperación de copias protegidas.

## C.0a. Criterio de capítulo leído (§2)

Tres modos en Ajustes → Lector: **Automático** (por defecto: llegar al final pasando páginas lo marca,
sin tiempo mínimo por página), **Preguntar si salto al final** (un salto con la barra de páginas o un
salto largo ofrece marcarlo) y **Manual**. Releer no desmarca ni baja lo leído. Sustituye el umbral de
0,7 s por página de la B.1. Va en las copias. Pruebas: `ReaderRestoreTest`, `StageC3Test`
(preferencias en las copias).

## C.0b. MyAnimeList (§3)

Preferencias (capítulos, estados, valoraciones, añadir obras nuevas, enviar lo pendiente al volver la
conexión, traer cambios). **Vincular no es añadir**: con «Añadir obras nuevas» apagado se vincula sin
tocar la lista. Las coincidencias por título dudosas (varias obras o tipo distinto) se proponen en la
ficha y no se envía nada hasta confirmarlas. Lo pendiente se envía con un trabajo único con red aunque
la app esté cerrada; los envíos son idempotentes. Ajustes muestra pendientes, errores y obras por
confirmar. Documentado en `docs/myanimelist.md`. Pruebas: `MalSyncTest`.

## C.0c. Selector +18 y etiquetas de la Biblioteca (§4, §5)

- Selector de tres modos: **Excluir +18** (rojo, por defecto), **Todos** (verde) y **Solo +18**
  (amarillo), con icono y texto. «Solo +18» muestra solo obras clasificadas como adultas con seguridad
  (nunca las desconocidas). Sin la edad confirmada siempre es «Excluir». Quien tenía el botón +18
  encendido pasa a «Todos». La Biblioteca y las fichas no cambian. Pruebas: `AdultFilterTest`.
- Etiquetas de las tarjetas proporcionales a la portada en 3 y 4 columnas: letra, márgenes y esquinas
  más pequeños; cada etiqueta mide lo que su texto. Pruebas: `LibraryCardsLayoutTest`.

## C.1. Obras equivalentes y búsquedas coherentes (§6, §11, §13)

- `WorkGrouper`: en Explorar, una tarjeta por obra con «en N fuentes». Se juntan resultados por
  identidad de Shiori o número de MyAnimeList, o por título exacto con un autor en común o un título
  distintivo; se separan si algo lo contradice (origen, autores, identificadores). **Nunca solo por
  parecido del título**; ante la duda quedan separados. «86» y «86: Operation High School» quedan
  aparte. Ninguna entrada se pierde: las demás quedan para la ficha.
- `TitleQueries.plan`: la búsqueda de una obra, la de MyAnimeList y el diagnóstico usan las mismas
  consultas (títulos guardados, alternativos y alias). Los títulos cortos o numéricos se buscan tal
  cual. Un tiempo agotado no se cuenta como «no existe».
- Una corrección manual de formato hecha en cualquiera de las fuentes agrupadas vale para la tarjeta.
- Pruebas: `WorkGroupingTest` (incluye los casos de regresión de la autorización con datos ficticios).

## C.2. Capítulos reales y comparación de fuentes (§7, §8, §9, §19)

- `ChapterClassifier` clasifica cada entrada **solo con sus datos** (título, número, idioma, grupo):
  historia, intermedios (decimales), partes, historias secundarias, especiales, avisos, comunicados,
  reseñas, publicidad, repetidos y sin clasificar (se conserva y se marca «dudoso»). Reglas en
  `docs/capitulos.md`.
- Los avisos, comunicados, reseñas y publicidad **no** son capítulos nuevos, ni el último capítulo,
  ni cuentan como leídos; lo ya guardado no se toca. Caso real: I Killed the Main Player en
  Mangas.in («141: Reseña», «140.1: Aviso») → la historia llega al 140.
- `Coverage`: capítulos de la historia distintos (las partes cuentan como su número), último, huecos,
  extras, avisos fuera, repetidos, idiomas.
- `ProviderRanking`: el orden es (1) tiene tu siguiente capítulo, (2) misma edición, (3) más capítulos
  de la historia, (4) último capítulo, (5) menos huecos, (6) menos fallos, (7) más rápida, (8) más
  extras; en empate gana la fuente activa. Se dice el motivo. «Recomendada» solo si se comprobaron
  todas; si no, «Mejor comprobada». **Nunca se cambia de fuente sin que lo elija el usuario.**
- **Comparación antes de vincular (§19)**: en «Buscar en otras fuentes», cada candidata se comprueba
  sola, de 3 en 3 (20 s como máximo cada una, caché de 6 h en memoria y en la tabla
  `provider_coverage`). Estados progresivos: «Sin comprobar», «Comprobando…», «N capítulos», «Error» o
  «Sin respuesta» con reintento. **Nunca se muestra 0 si no se sabe.** Con tres resultados se ve cuál
  tiene más sin tocar ninguno.
- **Comparador en la ficha**: «Fuentes de esta obra (N): comparar y cambiar» lista las fuentes ya
  vinculadas con su cobertura, la fecha de comprobación y la recomendación; «Leer en esta fuente»
  cambia sin repetir la búsqueda y conserva identidad, estado, valoración, historial y progreso.
- MyAnimeList elige la fuente con las mismas reglas.
- Pruebas: `ChapterCoverageTest` (16), `ChapterKindsRepoTest` (3), `C2ScreensTest` (2, con capturas).

## C.3. Capítulo alternativo, diagnóstico, copias y avisos (§10, §12, §14, §15)

- **Capítulo alternativo (§10)**: si un capítulo no carga, el lector ofrece «Buscar alternativa»: el
  mismo capítulo (mismo número, de la historia, volumen que no contradiga; entero o la misma parte;
  primero el mismo idioma) en las otras fuentes **ya vinculadas** a la obra. Se lee desde ahí con su
  origen a la vista; no cambia la fuente activa ni las descargas. Pruebas: `StageC3Test`.
- **Diagnóstico (§12)**: separa la fuente activa, otras fuentes con la obra, candidatas con otro
  título, sin resultados, con error, sin respuesta y sin consultar. Ya no dice «ninguna extensión» si
  la activa la encontró; cuenta capítulos de la historia. «Fuente activa» dice el nombre real (antes
  «?»).
- **Copias (§14)**:
  - Formato 3: una referencia reclamada por dos obras de la copia, o referencias que apuntan a obras
    distintas del móvil, **no unen obras**: se mantienen separadas y se informa («…se mantuvieron
    separadas»). Restaurar dos veces da lo mismo.
  - La lista de copias se relee al volver a Shiori (p. ej. del gestor de archivos).
  - La retención solo borra copias **automáticas** de la misma carpeta; nunca manuales, guardadas en
    archivo, de fuentes ni protegidas (prueba nueva).
  - Las preferencias nuevas (criterio de leído, MyAnimeList, +18) van en las copias.
  - **Copia protegida (previa a una migración)**: «Recuperar datos» la abre aparte, la actualiza a la
    versión actual con todas las migraciones (sin tocar el archivo original) y junta lo que falta con
    lo actual, sin borrar nada. Prueba: `IdentityTest.recoversDataFromAProtectedCopy` (copia v8).
- **Avisos (§15)**: los avisos y comunicados no generan notificaciones de capítulo nuevo; se mantiene
  la deduplicación sin impedir avisos futuros de la misma obra. `checkUpdates()` sigue revisando la
  fuente activa de cada obra. La etiqueta «Nuevo» hasta las 00:00 **sigue pendiente** (fase posterior).

## Estado de la etapa C

| # | Punto | Estado |
|---|---|---|
| C.0a | Criterio de leído | Implementado. Probado automáticamente. **Pendiente de comprobación** |
| C.0b | MyAnimeList | Implementado. Probado automáticamente (API simulada). **Pendiente de comprobación** con la cuenta real |
| C.0c | +18 y etiquetas | Implementado. Probado automáticamente y Probado (simulado): capturas. **Pendiente de comprobación** |
| C.1 | Agrupar obras y búsquedas | Implementado. Probado automáticamente (datos ficticios). **Pendiente de comprobación** con las fuentes del usuario |
| C.2 | Capítulos reales y comparación | Implementado. Probado automáticamente y Probado (simulado): capturas. **Pendiente de comprobación** |
| C.3 | Alternativa, diagnóstico, copias y avisos | Implementado. Probado automáticamente. **Pendiente de comprobación** |
| C.4 | Fuente activa, copia protegida | Implementado. Probado automáticamente. **Pendiente de comprobación** con la copia real |

Regresiones: la batería completa (308 pruebas; 1 omitida, la que usa la API real de MangaDex), Lint sin
errores (34 avisos) y la compilación release con R8 pasan en local. La v1.0.62 la compila la CI
(ejecución 62). Ninguno de los puntos está todavía **Verificado en dispositivo**.

## Riesgos y limitaciones de la etapa C

- La clasificación de capítulos depende del título y el número que publica cada fuente. Un aviso con
  un título normal («Capítulo 141») no se puede distinguir; uno sin número queda «sin clasificar»
  (cuenta, marcado como dudoso).
- La comprobación de cobertura descarga la lista de capítulos de cada candidata (no las páginas): con
  muchas candidatas tarda; por eso son 3 a la vez, máximo 16 automáticas y caché de 6 h.
- «Recomendada» compara solo lo comprobado; una fuente que no responde no entra en la comparación.
- El capítulo alternativo solo busca en fuentes ya vinculadas a la obra (no busca obras nuevas) y
  necesita la extensión instalada.
- Agrupar en Explorar es prudente: puede dejar separadas obras que sí son la misma si las fuentes no
  dan autores ni identificadores.
- La recuperación de la copia protegida junta datos; no deshace cambios posteriores ni sustituye lo
  actual.
- `checkUpdates()` solo revisa la fuente activa de cada obra.

## Qué comprobar en el móvil (v1.0.62)

1. Ajustes → Lector: probar los tres modos de «capítulo leído»; saltar al final con la barra en
   «Preguntar» debe ofrecer marcarlo.
2. Explorar: el selector +18 (Excluir / Todos / Solo +18) se recuerda; Biblioteca en 3 y 4 columnas:
   etiquetas pequeñas y enteras.
3. Explorar: una obra que esté en varias fuentes sale una sola vez con «en N fuentes»; «86» y
   «86: Operation High School» por separado.
4. I Killed the Main Player: la ficha y la tarjeta deben decir 140 capítulos de la historia; «141:
   Reseña» y «140.1: Aviso» marcados como «Aviso (no cuenta)».
5. Ficha → «Buscar en otras fuentes»: con varias candidatas se ve progresivamente «Comprobando…» y
   luego los capítulos de cada una, la «Recomendada» o «Mejor comprobada» y el motivo, sin elegir
   ninguna. Nunca un 0 mientras se comprueba.
6. Ficha → «Fuentes de esta obra»: comparar y cambiar de fuente; el progreso se mantiene.
7. Un capítulo que no carga: «Buscar alternativa» en el lector.
8. Menú de la ficha → diagnóstico: «Fuente activa» con el nombre real.
9. Copias: borrar una copia desde el gestor de archivos y volver: la lista se actualiza. La copia
   protegida que no se podía restaurar: «Recuperar datos».
10. MyAnimeList: preferencias, una obra con coincidencia dudosa (se propone en la ficha) y enviar lo
    pendiente tras el modo avión.
