# Shiori

*Shiori (栞) significa "marcapáginas" en japonés.*

App de Android para leer manga, manhwa y manhua **en español**. Hecha en Kotlin con Jetpack Compose.

## Qué hace (Fase 1)

- **Explorar**: búsqueda, filtros por tipo (Manga / Manhwa / Manhua), por géneros (en español) y orden
  (populares, actualizados, mejor valorados, nuevos). Solo muestra obras con capítulos en español.
- **Ficha de la obra**: portada, autores, géneros, sinopsis (en español si existe) y lista de capítulos
  en español (España y Latinoamérica) con su grupo de traducción.
- **Biblioteca** en cuadrícula de 2, 3 (por defecto) o 4 columnas o en lista (botón rápido o Ajustes → Biblioteca → Visualización), con 5 estados (Leyendo, Pausado, Plan para leer, Completado y Abandonado; el orden de las secciones se cambia en Ajustes), búsqueda, filtros por estado y formato, orden y "Gestionar lista" para mover o quitar varias obras a la vez.
- **Historial** por días (funciona sin conexión) y **Resumen**: capítulos leídos, tiempo leyendo, rachas, porcentaje de obras terminadas, estados, formatos, géneros favoritos y mapa de actividad del último año.
- **Copias de seguridad**: crea y restaura un archivo con biblioteca, progreso, historial, estadísticas, seguimiento de MyAnimeList (vínculos, capítulos leídos y valoración; nunca la sesión), ajustes, correcciones tuyas (formatos, tipos de capítulo y «Sí es» / «No es» de fuentes), repositorios (con favoritos), extensiones e idiomas; o exporta/importa solo las fuentes. Las extensiones nunca van en el archivo: se vuelven a descargar de sus repositorios y se comprueba su firma; si la llave de un repositorio cambió desde la copia, no se añade. También funciona con la copia automática de Google al reinstalar.
- **Identidad propia de cada obra** (desde la v1.0.47, base de datos v9): cada obra tiene un identificador de Shiori que no cambia al cambiar de fuente, al quitar una extensión, al desconectar MyAnimeList ni al cambiar su título; sus fuentes (MangaDex, extensiones) y su número de MyAnimeList son referencias de esa obra. Cambiar de fuente no crea otra obra ni borra nada: el progreso, el historial y las descargas de la fuente anterior se conservan, y en la nueva solo se marcan los capítulos que coinciden con seguridad. Nada se une solo. Antes de actualizar la base de datos se guarda una copia exacta en la carpeta privada de la app, y la actualización se deshace entera si algo falla. Las copias de seguridad nuevas (formato 3) incluyen las identidades; las anteriores se siguen pudiendo restaurar. Detalles en `docs/auditoria-v1.0.37.md`.
- **Inicio** personalizable (orden y secciones visibles): destacados con "Leer ahora" y "Mi lista", Continuar leyendo, Mi lista, Descubrimiento inteligente (Para ti según tus géneros, Gemas ocultas, Recién llegadas, Sorpréndeme), Top 10 de hoy, novedades y accesos por género.
- **Copias automáticas** (cada día por defecto, cada semana, cada mes o apagadas; se conservan las 3, 7, 14 o 30 más recientes, 7 por defecto) en la carpeta que elijas, por ejemplo Documentos/Shiori, para que sobrevivan a desinstalar la app. Antes de borrar una antigua se comprueba la nueva; las copias manuales y las previas a una actualización de la base de datos nunca se borran solas, y los archivos que no son de Shiori nunca se tocan. Desde Ajustes → Copias de seguridad se ve el tipo (con su icono), la fecha, el tamaño, la versión y el formato de cada una, se abre la carpeta y se restauran o se borran (con confirmación). La lista se relee al volver a Shiori (por ejemplo, del gestor de archivos). Una copia protegida (previa a una actualización de la base de datos) no se restaura encima: "Recuperar datos" la abre aparte y junta lo que falta sin borrar nada. Si una copia asocia una misma fuente a obras distintas, no se unen: se mantienen separadas y se informa. Al restaurar se dice, por tipo, cuántos registros había en la copia, cuántos eran nuevos, cuántos se actualizaron y cuántos ya estaban al día.
- **Contenido +18** desactivado por defecto: al permitirlo (Ajustes → Explorar y fuentes, o "Mostrar +18" en Extensiones) se pide confirmar la edad. Aun así, en Explorar se elige con el selector de tres modos, que en la fila muestra solo su icono y «+18» (los nombres están en su menú): **Excluir +18** (rojo, icono de prohibido; el de una instalación nueva), **Todos** (verde, doble marca) o **Solo +18** (amarillo, embudo: solo obras clasificadas como adultas con seguridad, nunca las desconocidas); se recuerda; los destacados de Inicio son siempre para todo público. +18 quiere decir **contenido sexual**, no madurez: manda MyAnimeList si se conoce la obra (géneros Hentai o Erotica, o contenido «black»), después las etiquetas explícitas de la fuente (hentai, porno, smut, erótico) y MangaDex. Etiquetas genéricas como «Adulto», «Maduro», seinen, violencia, gore, romance o ecchi no bastan: sin otra prueba la obra queda sin clasificar. En «Excluir +18», en el modo **Equilibrado** (por defecto) se ocultan las adultas (las desconocidas se ven) y en el **Estricto** también las desconocidas; siempre se ocultan las extensiones +18 enteras (por su repositorio o porque se declaran así); las portadas no se ocultan. El filtro nunca quita obras ni progreso de la biblioteca.
- **Búsqueda**: la obra cuyo título (o título alternativo) coincide con lo escrito sale primero. En "Todas las fuentes" hay tres modalidades: **Rápida** (proveedores principales), **Ampliada** (principales y secundarios; por defecto) y **Exhaustiva** (todas las activadas y compatibles, solo si se pide con "Buscar en todas"). Las prioridades de cada fuente (principal, secundaria, normal o excluida) se eligen en Ajustes → Explorar y fuentes. Los resultados aparecen según llegan, con un recuento de fuentes (con resultados, sin resultados, con error, sin respuesta a tiempo, pendientes): que una fuente no responda no significa que no tenga la obra. Las fuentes que fallan o tardan se saltan durante la sesión y la misma obra con el título en otro idioma ("Mi bias toma el último tren" / "My bias gets on the last train") se muestra una sola vez.
- **Formatos**: cada obra es Manga, Manhwa, Manhua, Formato incompatible o Sin clasificar, según datos fiables (MangaDex o las etiquetas de la fuente; nunca por el nombre de la extensión ni por el idioma; "webtoon" no implica Corea). Los cómics occidentales y las novelas (ligeras, web) no se muestran en Explorar ni en Inicio, según las etiquetas explícitas de cada obra (las adaptaciones a manga, manhwa o manhua sí). La clasificación se guarda en la obra y se puede corregir a mano en la ficha.
- **Tarjetas y calidad**: cada tarjeta de Explorar muestra portada, título, formato, capítulos (los que informa el proveedor, o "Sin comprobar"; un error nunca se muestra como 0) y proveedor. En Ajustes → Explorar y fuentes → "Calidad de resultados" se pueden ocultar obras sin portada, con 0 capítulos confirmados (por defecto), sin comprobar o de formato desconocido.
- **Descargas**: desde la ficha (por capítulo, los 5 o 10 siguientes, los no leídos o todos). Se guardan comprimidas (un .cbz por capítulo) dentro de la app, no salen en la galería y se leen sin internet. Pestaña "Descargas" en la biblioteca y en Ajustes: cola con progreso y obras en lista (por defecto) o en cuadrícula de 2, 3 o 4 columnas (independiente de la Biblioteca), con portada, formato, capítulos descargados, progreso y espacio. Tocar una obra abre su ficha con "Solo descargados" (sin conexión, solo eso; con conexión, el filtro se quita para ver y descargar el resto). Borrar uno, una obra o todo pide confirmación y nunca quita el progreso, el historial ni la obra de la Biblioteca. El progreso es el mismo en Biblioteca y Descargas, también leyendo sin conexión.
- **Apariencia**: temas listos (Shiori, AMOLED, Océano, Bosque, Atardecer, Lavanda, Claro) y rueda de color para cambiar el color principal, el secundario, el fondo, la etiqueta "NUEVO" y el color de cada estado de lectura.
- **Cambiar de fuente**: desde la ficha (icono de flechas o "Buscar en mis extensiones" si no hay capítulos) se busca la obra en las demás fuentes y se pasa a la elegida con su estado, capítulos leídos y vínculo con MyAnimeList. **Antes de elegir**, cada candidata se comprueba sola (de 3 en 3, con caché): "Comprobando…", sus capítulos de la historia, último capítulo, huecos y extras, o "Error"/"Sin respuesta" con reintento; nunca un 0 que no se sabe. Las novelas, los formatos incompatibles y las fuentes de otra obra nunca se recomiendan (se ven atenuadas con el motivo, y una fuente vinculada por error se puede separar sin borrar nada). La mejor se marca como "Recomendada" (o "Mejor comprobada" si faltan por comprobar) con el motivo: tiene tu siguiente capítulo, misma edición, más capítulos, último capítulo, menos huecos, menos fallos y rapidez, por ese orden. "Fuentes de esta obra" compara las ya vinculadas y cambia sin repetir la búsqueda. Nunca se cambia de fuente sola.
- **Capítulos reales**: cada entrada se clasifica por su título, número, idioma y grupo (historia, intermedios, partes, extras, especiales, avisos, comunicados, reseñas, publicidad, repetidos o sin clasificar). Los avisos y reseñas no cuentan como capítulos, ni como nuevos, ni como leídos (p. ej. «Capítulo 141: Reseña»). Reglas en `docs/capitulos.md`. Los capítulos de novela (texto) marcados en su título tampoco cuentan, y cada fuente vinculada se juzga por sus propios datos o por lo que digas («Sí es esta obra» / «No es»): una novela nunca se recomienda por estar vinculada.
- **Obras equivalentes**: en Explorar, la misma obra en varias fuentes sale en una sola tarjeta ("en N fuentes") cuando hay pruebas (identidad, MyAnimeList, título exacto con un autor en común); nunca solo por parecido del título ("86" y "86: Operation High School" quedan aparte).
- **Fichas**: los géneros se pliegan ("+N más") y los errores de las extensiones se explican en español (web caída, protegida por Cloudflare, o que la obra es una novela).
- **Extensiones por tipo** (Manga, Manhwa, Manhua, Cómics, Varios), deducido de su nombre, para filtrar las que no interesan en el catálogo (las obras se clasifican por sus propios datos, ver Formatos). En «Instaladas»: buscador por nombre, filtro por estado (operativas, suspendidas, con errores, deshabilitadas, incompatibles, pendientes) y activar o desactivar en bloque (con confirmación; no borra la biblioteca ni el progreso).
- **Explorar**: cada extensión muestra sus propios géneros y filtros; "Todas las fuentes" mezcla obras de MangaDex y de todas las extensiones, también con tipo, géneros o estado elegidos: MangaDex filtra en su servidor y las obras de las extensiones se filtran en el móvil con lo que dice cada fuente (un aviso explica lo que no se puede filtrar). MangaDex es un proveedor más: en Ajustes → MyAnimeList se elige dónde buscar fuente primero (MangaDex, extensiones o solo extensiones).
- **Información técnica** en la ficha: identificador permanente de Shiori, número de MyAnimeList y referencias de cada proveedor (con botón para copiarlos), y un **diagnóstico de capítulos** que compara lo que devuelve cada fuente con lo que muestra Shiori y separa la fuente activa (por su nombre), otras fuentes con la obra, candidatas con otro título, sin resultados, con error, sin respuesta y sin consultar (solo lee; el texto se puede copiar).
- **Disponibilidad real** en la ficha: disponible para continuar, al día, traducción incompleta (la fuente no llega a tu capítulo), sin capítulos en español, sin proveedor, sin comprobar o error de consulta. "Buscar fuente" revisa también las obras cuya fuente se queda corta y, si otra fuente comprobada tiene más capítulos, la ficha la propone; nunca se cambia sola.
- **Lector**:
  - Páginas de derecha a izquierda (manga) o de izquierda a derecha, con zoom.
  - Scroll vertical continuo (manhwa/manhua).
  - Modo automático según el tipo de obra; se puede cambiar por obra.
  - Guarda capítulo, página y altura dentro de la página: si sales a mitad del capítulo 8 (o Android cierra la app en segundo plano), vuelves al mismo sitio. Releer no desmarca nada.
  - Capítulo leído (Ajustes → Lector): **Automático** (llegar al final pasando páginas, sin tiempo mínimo; un salto al final no lo marca y el lector ofrece marcarlo), **Preguntar si salto al final** o **Manual**.
  - Botón "Capítulos" en los controles: lista con el actual resaltado, búsqueda por número o nombre, leídos y descargados (sin conexión, solo los descargados).
  - "Reintentar" en una página que no carga: la vuelve a pedir sin caché y, si sigue fallando, pide de nuevo a la fuente la lista de páginas; explica el motivo. Si el capítulo no carga, "Buscar alternativa" lo busca (mismo número y parte) en las otras fuentes vinculadas a la obra y lo lee desde ahí, sin cambiar la fuente activa. Desde la propia página que falla también se puede buscar alternativa (en las vinculadas y, si no, en otras fuentes, con límites); se abre el capítulo entero en la otra fuente.
  - Precarga del capítulo siguiente (Ajustes → Lector: 0, 1 o 2 capítulos, solo con Wi-Fi por defecto; si lo desactivas, también con datos móviles) y caché de imágenes configurable (150 MB a 1 GB). Al cambiar de capítulo se cancelan las peticiones del anterior; solo se recuerda lo de los capítulos que se van a precargar, y si se pierde el Wi-Fi con «solo Wi-Fi» la precarga se para.
  - Página que no carga: «Reintentar página», «Buscar alternativa» (el capítulo entero en otra fuente; si no lo encuentra dice cuántas fuentes y candidatas revisó y ofrece «Ampliar búsqueda») y «Diagnóstico».
  - Tiras de más de 16 384 px de alto: se decodifican por partes sin perder nitidez (con el mismo límite de memoria).
  - Botón "Continuar" en la ficha y paso automático al siguiente capítulo.
- **Capítulos en la ficha**: botón de orden (del 1 al último o al revés, recordado por obra; admite decimales, especiales y volúmenes) y botón para ir al capítulo actual sin abrir el lector.
- **Buscar capítulos nuevos a mano** (deslizar en Biblioteca o Calendario): progreso "N de M obras", botón Cancelar y mensaje al terminar; una fuente que no responde no la bloquea.
- **Actualizaciones** desde GitHub Releases: aviso con tres botones en columna ("Actualizar ahora", "Más tarde" u "Omitir esta versión"); muestra el porcentaje y los MB descargados, luego "Instalando…", y al terminar llega una notificación para volver a abrir Shiori.
- **MyAnimeList** (opcional, Ajustes → MyAnimeList): se conecta en el navegador (Shiori nunca ve la contraseña). Lo que cambias en Shiori (estado y capítulos leídos) se envía solo a los pocos segundos; cada pocas horas se sincroniza en los dos sentidos (gana el lado que cambió; los capítulos leídos solo avanzan) y lo leído en MyAnimeList se marca al abrir la ficha. "Importar mi lista" trae **toda** la lista (estado, valoración y capítulos leídos) y luego busca dónde leer cada obra en MangaDex y en las extensiones instaladas, comprobando que es la misma obra (título, autores, país) y que tiene capítulos; las que no se encuentran quedan en la biblioteca como **Sin fuente** sin perder nada, y se les puede buscar fuente más tarde (Ajustes) o a mano desde su ficha ("Buscar en otras fuentes" prueba todos los títulos conocidos de la obra y avisa de las fuentes que no respondieron). MyAnimeList solo sigue y describe las obras: no es una fuente de lectura, y MangaDex no es obligatorio. Cuando una obra tiene número de MyAnimeList, sus datos (tipo, títulos, autores, géneros, capítulos y estado) se consultan con la cuenta o sin ella, se guardan 30 días y se ven en la ficha con su fecha; su tipo decide el formato y sus géneros, el +18. Si la fuente tiene menos capítulos de los leídos, se marcan los que hay y el resto al salir, sin bajar nunca el progreso en MyAnimeList. Las obras se vinculan solas (por MangaDex o por el título exacto, también en inglés o con un alias guardado) y en la ficha se pueden vincular a mano, por Título (por defecto; también en español, con los títulos que da la fuente y a través de MangaDex), por Número o por Enlace de MyAnimeList ("86" se busca como título); nada se vincula por parecido, y lo escrito se puede guardar como otro título de la obra. La sesión se guarda cifrada con una clave de Android Keystore y no entra en ninguna copia de seguridad; al desconectar la cuenta se conservan los vínculos y el progreso importado. Cada vínculo guarda de qué cuenta de MyAnimeList es: si se conecta otra cuenta, el seguimiento de la anterior no se le envía ni se mezcla, salvo que lo pases a mano ("Revisar vínculos" → "Pasar a esta cuenta", con confirmación). "Revisar vínculos" muestra, sin cambiar nada, cuántos vínculos hay, cuáles son de obras que ya no están en la biblioteca, duplicados, de qué cuenta son y cómo está guardada la sesión.
  Preferencias (Ajustes → MyAnimeList): qué se envía (capítulos, estados, valoraciones), si se añaden obras nuevas a la lista (vincular no es añadir), enviar lo pendiente al volver la conexión (aunque la app esté cerrada) y traer cambios. Una coincidencia dudosa se propone en la ficha y no se envía nada hasta confirmarla. Detalles en `docs/myanimelist.md`.
- Sin cuentas obligatorias: instalar y usar.

## Fuente de contenido

[MangaDex](https://mangadex.org) mediante su API pública. Las traducciones son de los grupos de
scanlation que aparecen en cada capítulo. App personal, sin anuncios ni fines comerciales.

## Compilar

Requiere JDK 21 y el SDK de Android (plataforma 37.1).

```bash
./gradlew assembleRelease          # APK en app/build/outputs/apk/release/
./gradlew testDebugUnitTest        # tests
./gradlew testDebugUnitTest -DliveTests=true   # incluye prueba contra la API real de MangaDex
```

GitHub Actions compila en cada push. En `main`, si están configurados los secretos de firma
(`KEYSTORE_BASE64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`),
publica una Release `v1.0.<n>` con el APK (las antiguas se borran a mano con Actions → «Limpiar versiones»). Después, otro trabajo instala ese APK en un emulador Android y ejecuta la extensión de prueba («sonda»).
Con el secreto `MAL_CLIENT_ID` (Client ID de una app registrada en MyAnimeList, tipo "Android",
con redirección `shiori://mal-callback`) se activa la conexión con MyAnimeList; sin él, Ajustes lo indica.

## Hecho en la Fase 2

- Aviso de capítulos nuevos (revisión cada 6 horas, con notificación) y etiqueta **NUEVO · N** en la biblioteca, que dura hasta la medianoche local aunque abras la obra o la leas. Los capítulos los apunte quien los apunte (la revisión, actualizar a mano, Inicio, Calendario o la ficha) quedan en un registro único: se avisa una vez por obra y capítulo, cada obra con su propio aviso, y lo pendiente se avisa al abrir la app. Abrir la ficha quita su aviso.
- Calendario semanal: qué día suele actualizarse cada obra de tu biblioteca (estimado con las fechas
  de los capítulos en español).

## Extensiones (compatibles con Mihon)

- Botón **+** en Inicio (o Ajustes → Extensiones). Shiori no trae ningún repositorio: el usuario pega
  una vez la dirección del repositorio compatible con Mihon que quiera usar.
- Solo se listan las extensiones con fuentes en español (`es`, `es-419`).
- **Carga bajo demanda** (desde la v1.0.56): al abrir Shiori las extensiones se listan desde un índice sin ejecutar su código; cada una se carga la primera vez que se usa (como mucho 3 a la vez) y las desactivadas nunca. Con unas 200 instaladas, Explorar aparece al momento y se va llenando según responden las fuentes.
- Se instalan en la carpeta privada de la app (sin root ni Shizuku) y solo si están firmadas con la
  llave que publica el repositorio. Se pueden actualizar, desactivar o desinstalar una a una.
- Sus obras aparecen en **Explorar** (selector de fuente; "Todas las fuentes" busca a la vez en
  MangaDex y en las extensiones y junta las obras repetidas).
- **Estabilidad** (desde la v1.0.54): una extensión que no encaja con esta versión de Shiori no cierra
  la app. Su fallo se anota y se ve en Extensiones con el motivo (operativa, sin comprobar, error de
  conexión, tiempo agotado, error de búsqueda o de capítulos, incompatibilidad, error de
  inicialización, suspendida, desactivada por ti); solo una incompatibilidad confirmada la desactiva
  sola (nunca se desinstala), los tiempos agotados solo la suspenden un rato de las búsquedas en muchas
  fuentes, y se puede «Volver a comprobar» o «Copiar informe» (sin datos personales). Al cambiar de
  versión la extensión o Shiori, se vuelve a comprobar.
- **Operativa con fallos** (desde la v1.0.58): si una extensión busca bien pero falla en algo concreto
  (p. ej. una ficha), se indica en qué falla y sigue usándose. «Comprobar las que se ven» y «Comprobar
  todas» las vuelven a comprobar en segundo plano (4 a la vez, con progreso y cancelación); las
  desactivadas por ti no se tocan. En Explorar, «¿Qué fuentes?» explica cuántas fuentes se consultan y por qué.
- **Fuentes de formato incompatible o mixtas** (Ajustes → Fuentes de búsqueda): una fuente que solo
  publica cómics occidentales o novelas se puede marcar para no consultarla; Explorar lo propone cuando
  hay indicios, pero siempre decide el usuario.
- **Modo seguro**: si Shiori se cierra varias veces seguidas, arranca sin ejecutar extensiones
  (biblioteca, progreso, descargas, ajustes y MyAnimeList intactos) y deja reactivarlas una a una.
- **Comprobar el motor** (Extensiones → «Motor de extensiones»): ejecuta una extensión de prueba
  incluida en la app que usa la API compartida (Kotlin, kotlinx.serialization, corrutinas, OkHttp,
  Okio, Jsoup, RxJava, Injekt, QuickJS, preferencias y la API de Mihon) y dice si todo encaja.
- La compilación release comprueba sola que R8 no ha cambiado la API que usan las extensiones
  (clases, firmas, modificadores y herencia); si cambia algo, no se publica.
- La API para extensiones (`eu.kanade.tachiyomi.*`, extensions-lib 1.6) está adaptada de
  [Mihon](https://github.com/mihonapp/mihon) bajo licencia Apache 2.0.

## Próximas fases

Lo aprobado para fases posteriores (incluidas las etapas B y C de la segunda auditoría) está en
`docs/hoja-de-ruta.md`; el estado de las auditorías y de cada corrección, en
`docs/auditoria-v1.0.37.md`, `docs/auditoria-v1.0.51.md` y `docs/auditoria-v1.0.62.md`.
