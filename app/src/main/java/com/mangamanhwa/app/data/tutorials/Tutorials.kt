package com.mangamanhwa.app.data.tutorials

import com.mangamanhwa.app.data.tutorials.TutorialTarget.CALENDAR
import com.mangamanhwa.app.data.tutorials.TutorialTarget.DOWNLOADS
import com.mangamanhwa.app.data.tutorials.TutorialTarget.EXPLORE
import com.mangamanhwa.app.data.tutorials.TutorialTarget.EXTENSIONS
import com.mangamanhwa.app.data.tutorials.TutorialTarget.LIBRARY
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_APPEARANCE
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_AUTO_DOWNLOADS
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_BACKUP
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_CALENDAR
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_EXPLORE
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_LIBRARY
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_MAL
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_READER
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_STORAGE
import com.mangamanhwa.app.data.tutorials.TutorialTarget.SETTINGS_UPDATES
import com.mangamanhwa.app.data.tutorials.TutorialTarget.WELCOME

/**
 * Contenido del centro de tutoriales. Cada tema explica algo que Shiori hace hoy, con los nombres que se
 * ven en pantalla. Al cambiar una función hay que actualizar aquí su tema, y también el índice público
 * docs/usuario/tutoriales.md (regla permanente de mantenimiento en docs/documento-maestro.md): un retoque no
 * cambia la revisión del tema; un rediseño sustancial la sube y dice qué cambió («changes»).
 */
object Tutorials {
    val categories: List<TutorialCategory> by lazy {
        listOf(start(), extensions(), explore(), library(), sources(), reader(), downloads(), mal(), calendar(), backups(), customize(), trouble())
    }

    val topics: List<TutorialTopic> get() = categories.flatMap { it.topics }

    fun category(id: String): TutorialCategory? = categories.firstOrNull { it.id == id }

    fun topic(id: String): TutorialTopic? = topics.firstOrNull { it.id == id }

    fun search(query: String): List<TutorialHit> = TutorialSearch.search(categories, query)

    private fun start() = category("primeros-pasos", "Primeros pasos", "Qué es Shiori y cómo empezar", TutorialIcon.START) {
        topic("que-es", "Qué es Shiori", "Un lector y una biblioteca de manga, manhwa y manhua") {
            p("Shiori es una app para Android con la que buscas obras, las guardas en tu Biblioteca con su estado de lectura y las lees en español, también sin conexión.")
            p("Las obras se leen desde MangaDex (sin cuenta) o desde extensiones compatibles con Mihon que tú añades. Shiori no trae extensiones ni repositorios: decides tú de dónde lees.")
            p("Además lleva tu progreso capítulo a capítulo, avisa de capítulos nuevos, calcula qué día suele salir cada obra, descarga capítulos y, si quieres, sincroniza tu lista con MyAnimeList.")
            image("inicio", "Inicio de Shiori (datos de ejemplo).")
            tip("No hace falta ninguna cuenta para usar Shiori.")
        }
        topic("tipos", "Qué tipos de obras admite", "Manga, manhwa y manhua en español") {
            p("Shiori está pensado para manga (Japón), manhwa (Corea) y manhua (China), con capítulos en español de España y Latinoamérica.")
            p("Cada obra se clasifica por datos fiables (MangaDex, MyAnimeList o las etiquetas de la fuente), nunca solo por el nombre de la extensión o el idioma. Si no hay datos, queda «Sin clasificar».")
            p("Los cómics occidentales y las novelas (ligeras o web) no se muestran en Explorar ni en Inicio: son «Formato incompatible». Las adaptaciones a manga, manhwa o manhua de una novela sí se muestran.")
            tip("Si un formato está mal, puedes corregirlo en la ficha de la obra con «Corregir formato».")
        }
        topic("instalar", "Instalación y actualización", "Descargar el APK y recibir versiones nuevas") {
            steps(
                "Descarga el archivo .apk de la última versión en la página de Shiori en GitHub (Releases).",
                "Ábrelo en el móvil. Android pedirá permiso para instalar aplicaciones desde el navegador o el gestor de archivos: es el permiso normal para instalar fuera de Google Play.",
                "Abre Shiori. Requiere Android 8.0 o posterior.",
            )
            p("Cuando hay una versión nueva, Shiori muestra un aviso con «Actualizar ahora», «Más tarde» u «Omitir esta versión». Se descarga mostrando el porcentaje y se instala encima, sin perder nada: todas las versiones van firmadas con la misma llave.")
            go(SETTINGS_UPDATES)
        }
        topic("configuracion", "Configuración inicial", "Lo primero que conviene hacer") {
            steps(
                "Añade un repositorio de extensiones y elige qué extensiones en español instalar (botón + de Inicio). MangaDex funciona sin extensiones.",
                "Busca obras en Explorar y guárdalas en la Biblioteca con su estado.",
                "En Ajustes › Copias de seguridad elige una carpeta (por ejemplo Documentos/Shiori) para que las copias automáticas sobrevivan a desinstalar la app.",
                "Opcional: conecta MyAnimeList en Ajustes › MyAnimeList.",
                "Opcional: elige colores en Ajustes › Apariencia.",
            )
            go(EXTENSIONS)
            go(SETTINGS_BACKUP)
        }
        topic("permisos", "Permisos", "Qué pide Shiori y para qué") {
            p("Shiori pide muy pocos permisos:")
            steps(
                "Notificaciones (Android 13 o posterior): para avisarte de capítulos nuevos y de copias de seguridad. Si lo rechazas, Shiori sigue apuntando los capítulos nuevos y el Calendario funciona igual.",
                "Instalar aplicaciones: Android lo pide la primera vez que actualizas Shiori desde el propio aviso.",
                "Acceso a una carpeta: solo la que tú elijas para las copias de seguridad.",
            )
            p("Las extensiones no se instalan como apps ni reciben permisos propios: se guardan dentro de Shiori.")
        }
        topic("navegacion", "Navegación principal", "Las cinco pestañas y los accesos rápidos") {
            p("La barra inferior tiene cinco pestañas:")
            steps(
                "Inicio: destacados, Continuar leyendo, tus novedades y descubrimientos. Arriba están los botones de Tutoriales (birrete), Personalizar inicio y Extensiones (+).",
                "Biblioteca: tus obras por estado, Historial, Resumen y Descargas.",
                "Explorar: busca y filtra obras en MangaDex y en tus extensiones.",
                "Calendario: qué día sale cada obra que sigues.",
                "Ajustes: todas las preferencias, también estos tutoriales.",
            )
            p("Tocar una obra abre su ficha: capítulos, estado, fuentes, descargas y publicación.")
            go(WELCOME)
        }
        topic("inicio", "Inicio y su personalización", "Secciones de Inicio y cómo ordenarlas") {
            p("Inicio reúne: Destacados (con «Leer ahora» y «Mi lista»), Continuar leyendo, Mi lista, Descubrimiento inteligente, Top 10 de hoy, Nuevos capítulos de tu biblioteca, Últimas actualizaciones y Explorar por género.")
            steps(
                "Pulsa el botón de Personalizar inicio (arriba a la derecha).",
                "Sube, baja u oculta cada sección.",
                "Guarda. «Restablecer» vuelve al orden original.",
            )
            tip("Desliza hacia abajo en Inicio para recargarlo.")
        }
    }

    private fun extensions() = category("extensiones", "Extensiones y repositorios", "Añadir, instalar y gestionar fuentes", TutorialIcon.EXTENSIONS) {
        topic("conceptos", "Fuente, extensión y repositorio", "Las tres piezas y en qué se diferencian") {
            p("Una fuente es una web o servicio con obras (MangaDex, o la web que lee una extensión).")
            p("Una extensión es un pequeño programa que sabe leer una fuente concreta. Shiori es compatible con las extensiones de Mihon (extensions-lib 1.6) y solo muestra las que tienen fuentes en español.")
            p("Un repositorio es una lista de extensiones publicada por terceros, con la llave con la que firma sus extensiones.")
            image("extensiones", "Extensiones › Primeros pasos.")
            warn("Shiori no trae, no recomienda ni revisa ningún repositorio. Que una dirección sea válida no significa que el repositorio sea seguro ni que esté autorizado.")
        }
        topic("buscar-repositorio", "Encontrar y evaluar un repositorio", "Cómo elegir uno con criterio") {
            p("Shiori no incluye recomendaciones: no hay ningún repositorio cuya seguridad, compatibilidad y condiciones de distribución se hayan podido comprobar de forma verificable. Por eso no se proponen direcciones concretas.")
            p("Para decidir si añades uno, comprueba:")
            steps(
                "Que lo publique alguien a quien conozcas o un proyecto con historial público (por ejemplo, la comunidad de Mihon).",
                "Que la dirección empiece por https:// y termine normalmente en index.min.json.",
                "Que publique su llave de firma: sin llave, Shiori no instala nada de él.",
                "Qué ofrece: al leerlo, Shiori dice cuántas extensiones tienen fuentes en español y cuántas son solo para adultos.",
                "Que las webs que leen sus extensiones te parezcan de confianza y que respetes las condiciones de cada web.",
            )
            tip("Añadir un repositorio no instala nada. Puedes añadirlo, mirar qué ofrece y quitarlo si no te convence.")
        }
        topic("anadir-repositorio", "Añadir un repositorio por su URL", "Pegar la dirección y comprobarla") {
            steps(
                "Pulsa + en Inicio (o Ajustes › Explorar y fuentes › Extensiones).",
                "En «Añadir un repositorio», pega la dirección. Opcionalmente, ponle un nombre.",
                "Pulsa «Comprobar y añadir».",
            )
            p("Antes de pedir nada, Shiori comprueba que la dirección sea https://, que tenga dominio y que no sea el archivo .apk de una extensión. Después lee el repositorio y dice qué ofrece.")
            image("repositorios", "Repositorios añadidos, con favorito y nombre.")
            go(EXTENSIONS)
        }
        topic("compatibilidad", "Comprobar la compatibilidad", "Qué significa cada estado") {
            p("En «Instaladas», cada extensión muestra su estado: operativa, sin comprobar, error de conexión, tiempo agotado, error de búsqueda o de capítulos, incompatible, suspendida o desactivada por ti.")
            steps(
                "Usa los filtros (Operativas, Suspendidas, Con errores, Deshabilitadas, Incompatibles, Pendientes).",
                "«Comprobar las que se ven» o «Comprobar todas» las revisan en segundo plano, 4 a la vez, con progreso y cancelación.",
                "Toca una extensión para ver el motivo, «Volver a comprobar» o «Copiar informe» (sin datos personales).",
            )
            p("Solo una incompatibilidad confirmada desactiva una extensión sola; nunca se desinstala sola. «Motor de extensiones» prueba con una extensión incluida que todo el motor funciona.")
        }
        topic("instalar", "Instalar una extensión", "Una a una o todas a la vez") {
            steps(
                "En Extensiones, abre «Disponibles en español».",
                "Pulsa «Instalar» en la que quieras, o «Instalar todas» (pide confirmación).",
                "Sus obras aparecen en Explorar al momento.",
            )
            p("Cada extensión se instala solo si está firmada con la llave que publica su repositorio, y se guarda en la carpeta privada de Shiori (sin root ni Shizuku). «Actualizar» o «Actualizar todo» instalan versiones nuevas, que deben venir firmadas con la misma llave.")
        }
        topic("idiomas", "Selección de idiomas", "Español de España y de Latinoamérica") {
            p("En «Idiomas de las fuentes» eliges qué variantes de español quieres (es, es-419). Debe quedar al menos un idioma activado.")
            p("Shiori solo lista extensiones y capítulos en español.")
        }
        topic("activar", "Habilitar y deshabilitar extensiones", "Sin perder biblioteca ni progreso") {
            steps(
                "En «Instaladas», toca el interruptor de una extensión para activarla o desactivarla.",
                "Para varias a la vez: filtra o busca y usa «Activar las que se ven» o «Desactivar las que se ven» (con confirmación).",
            )
            p("Una extensión desactivada no se carga ni se consulta, pero tu biblioteca y tu progreso no cambian.")
        }
        topic("prioridades", "Prioridades de las fuentes", "Principal, secundaria, normal o excluida") {
            p("En Ajustes › Explorar y fuentes › Fuentes de búsqueda eliges la prioridad de cada fuente:")
            steps(
                "Principal: se consulta siempre, también en la búsqueda rápida.",
                "Secundaria: se suma en la búsqueda ampliada.",
                "Normal: solo en la exhaustiva.",
                "Excluida: no se consulta en Explorar (sigue instalada).",
                "Formato incompatible o Mixta: para fuentes de cómics occidentales o novelas, o que mezclan formatos.",
            )
            go(SETTINGS_EXPLORE)
        }
        topic("seguridad", "Seguridad y firmas", "Cómo protege Shiori lo que instalas") {
            steps(
                "Solo se admiten repositorios https://.",
                "Cada extensión debe estar firmada con la llave que publica su repositorio; las actualizaciones, con la misma llave que la versión instalada.",
                "Las extensiones se ejecutan dentro de Shiori, sin permisos propios.",
                "Si una extensión falla, se aísla sin cerrar la app; tras varios cierres seguidos Shiori arranca en modo seguro.",
            )
            image("repositorios-seguridad", "Extensiones › Seguridad y compatibilidad.")
            warn("Una firma correcta garantiza que la extensión viene de ese repositorio, no que el repositorio o la web sean de fiar.")
        }
        topic("favoritos", "Repositorios favoritos", "Qué hace la estrella") {
            p("Marca un repositorio con la estrella para hacerlo favorito. Si dos repositorios ofrecen la misma extensión, se usa la del favorito. «Solo favoritos» filtra la lista.")
            p("También puedes renombrar un repositorio con el lápiz o quitarlo con la papelera: lo ya instalado sigue funcionando.")
        }
        topic("exportar", "Importar y exportar la configuración", "Llevar tus fuentes a otro móvil") {
            steps(
                "En Extensiones, «Exportar lista» guarda tus repositorios (nombre, favorito y llave), las extensiones instaladas y los idiomas.",
                "En el otro móvil, «Importar lista» lo recupera.",
            )
            p("Al importar se vuelve a comprobar cada dirección y su llave: si la llave cambió, ese repositorio no se añade. Las extensiones nunca van dentro del archivo: se descargan de nuevo y se comprueba su firma.")
        }
        topic("eliminar", "Eliminar extensiones", "Desinstalar sin perder tus obras") {
            steps(
                "Toca la extensión en «Instaladas» y pulsa «Desinstalar».",
                "Para todas: «Desinstalar todas» (pide confirmación).",
            )
            p("Tus obras, progreso e historial se conservan: cada obra tiene su propia identidad en Shiori. Si vuelves a instalar la extensión, siguen ahí.")
        }
        topic("falla", "Qué hacer si una extensión falla", "Pasos ordenados") {
            steps(
                "Mira su estado en «Instaladas»: el motivo dice si es la conexión, la web (caída o protegida por Cloudflare) o una incompatibilidad.",
                "Pulsa «Volver a comprobar».",
                "Busca una actualización («Buscar actualizaciones»).",
                "Si la obra existe en otra fuente, cámbiala desde su ficha (ver Fuentes y comparaciones).",
                "Si sigue fallando, «Copiar informe» y envíalo a quien mantiene la extensión.",
            )
            tip("Un tiempo agotado solo suspende la extensión un rato de las búsquedas en muchas fuentes; no la desactiva.")
        }
    }

    private fun explore() = category("explorar", "Explorar y búsqueda", "Encontrar obras y filtrarlas", TutorialIcon.EXPLORE) {
        topic("rapida", "Búsqueda rápida", "La más ligera") {
            p("En Explorar, con «Todas las fuentes» elegido, escribe el título y elige la modalidad «Rápida»: solo consulta los proveedores principales.")
            p("La obra cuyo título (o título alternativo) coincide con lo escrito sale primero.")
            image("explorar", "Explorar con resultados de ejemplo.")
            go(EXPLORE)
        }
        topic("ampliada", "Búsqueda ampliada", "La de serie") {
            p("«Ampliada» consulta los proveedores principales y los secundarios. Es la modalidad por defecto.")
            p("Los resultados aparecen según llegan, con un recuento de fuentes: con resultados, sin resultados, con error, sin respuesta a tiempo y pendientes.")
        }
        topic("exhaustiva", "Búsqueda exhaustiva", "Todas las fuentes activadas") {
            p("La exhaustiva consulta todas las fuentes activadas y compatibles. No se guarda como modalidad: se pide cada vez con «Buscar en todas», porque tarda más y hace más peticiones.")
        }
        topic("limites", "Diferencias entre modalidades", "Límites y cómo leer los resultados") {
            steps(
                "Rápida: menos fuentes, respuesta inmediata.",
                "Ampliada: equilibrio entre rapidez y cobertura.",
                "Exhaustiva: máxima cobertura, más lenta.",
            )
            p("Que una fuente no responda no significa que no tenga la obra. Las fuentes que fallan o tardan se saltan durante la sesión. «¿Qué fuentes?» explica cuántas se consultan y por qué.")
            go(SETTINGS_EXPLORE)
        }
        topic("generos", "Géneros y formatos", "Filtrar por tipo, género y estado") {
            steps(
                "Pulsa «Géneros y filtros».",
                "Elige formato (Manga, Manhwa, Manhua), géneros, estado y orden (Populares, Actualizados, Mejor valorados, Nuevos).",
                "Con una extensión elegida, se ven sus propios géneros y filtros.",
            )
            p("En «Todas las fuentes», MangaDex filtra en su servidor y las obras de las extensiones se filtran en el móvil con lo que dice cada fuente; un aviso explica lo que no se puede filtrar.")
        }
        topic("adultos", "Filtro +18", "Excluir, Todos o Solo +18") {
            p("El contenido +18 está desactivado de serie. Para permitirlo, actívalo en Ajustes › Explorar y fuentes (o «Mostrar +18» en Extensiones) y confirma tu edad.")
            p("Después, el selector +18 de Explorar tiene tres modos: Excluir +18 (rojo), Todos (verde) y Solo +18 (amarillo; solo obras clasificadas como adultas con seguridad). Se recuerda.")
            p("+18 quiere decir contenido sexual, no madurez: géneros como violencia, gore, romance o ecchi no bastan por sí solos.")
            go(SETTINGS_EXPLORE)
        }
        topic("modos", "Modos Equilibrado y Estricto", "Qué pasa con las obras sin clasificar") {
            p("Con «Excluir +18»:")
            steps(
                "Equilibrado (de serie): oculta las obras identificadas como adultas y muestra las que no se sabe.",
                "Estricto: oculta también las que no se sabe.",
            )
            p("El filtro nunca quita obras ni progreso de tu Biblioteca.")
        }
        topic("desconocidos", "Resultados desconocidos", "«Sin comprobar», «Sin clasificar» y errores") {
            steps(
                "«Sin comprobar»: aún no se sabe cuántos capítulos en español tiene; nunca se muestra 0 si no se sabe.",
                "«Sin clasificar»: no hay datos fiables de su formato.",
                "Una fuente con error o sin respuesta no se cuenta como «sin resultados».",
            )
            p("En Ajustes › Explorar y fuentes › Calidad de resultados puedes ocultar obras sin portada, con 0 capítulos confirmados (de serie), sin comprobar o de formato desconocido.")
        }
        topic("agrupacion", "Agrupación de obras", "La misma obra en varias fuentes") {
            p("Cuando hay pruebas (identidad de Shiori, MyAnimeList, título exacto con un autor en común), la misma obra en varias fuentes sale en una sola tarjeta «en N fuentes».")
            p("Nunca se agrupa solo por parecido del título: una obra y su spin-off con el mismo comienzo quedan aparte.")
        }
    }

    private fun library() = category("biblioteca", "Biblioteca", "Tus obras, estados, historial, valoraciones y reseñas", TutorialIcon.LIBRARY) {
        topic(
            "anadir", "Añadir y quitar obras", "Guardar una obra con su estado",
            revision = 2,
            changes = "Quitar ahora se hace con «Quitar…»: eliges de dónde (Shiori, MyAnimeList o los dos) y ves qué se conserva.",
        ) {
            steps(
                "Abre la ficha de una obra y pulsa «Guardar en la biblioteca».",
                "Elige su estado.",
                "Para quitarla: en la ficha, pulsa el botón de su estado y «Quitar…»; eliges de dónde quitarla y ves qué se conserva. Para varias a la vez, «Gestionar lista» en la Biblioteca (solo de Shiori).",
            )
            p("Quitar una obra de la Biblioteca no borra nada tuyo: progreso, historial, valoración, reseña, marcadores, notas y descargas se quedan, y vuelven si la añades otra vez.")
            p("Al leer un capítulo, la obra entra sola en «Leyendo» (si estaba en Plan para leer, Pausado o Abandonado, se mueve; Completado se respeta).")
            image("biblioteca", "Biblioteca en cuadrícula (obras de ejemplo).")
        }
        topic("estados", "Estados de lectura", "Leyendo, Pausado, Plan para leer, Completado y Abandonado") {
            steps(
                "Leyendo: lo que sigues ahora. Sale en el Calendario y recibe avisos.",
                "Pausado: lo dejaste un tiempo. En el Calendario solo si lo activas.",
                "Plan para leer: pendiente de empezar.",
                "Completado: terminado.",
                "Abandonado: no lo vas a seguir.",
            )
            p("El menú de estados de la Biblioteca dice cuántas obras tienes en cada uno. El estado de lectura es tuyo: no es el de publicación de la obra (En publicación, Finalizada…), que se filtra aparte.")
            p("El orden de las secciones se cambia en Ajustes › Biblioteca.")
            go(SETTINGS_LIBRARY)
        }
        topic(
            "visualizacion", "Cuadrículas, listas y tarjetas", "2, 3 o 4 columnas, o lista, y qué dice cada tarjeta",
            revision = 3,
            changes = "Las tarjetas muestran también tu valoración en Shiori (★ y la nota).",
        ) {
            p("Usa el botón de visualización de la Biblioteca o Ajustes › Biblioteca › Visualización para elegir cuadrícula de 2, 3 (de serie) o 4 columnas, o lista.")
            steps(
                "Arriba de la portada: el formato, «NUEVO» si hay capítulos nuevos hoy y «SIN FUENTE» si aún no tiene dónde leerse.",
                "Abajo de la portada: tu valoración en Shiori (★ 8,5) si la tiene, «N por leer» (los capítulos que te quedan según la numeración de su fuente) y el icono de descarga si tienes capítulos descargados para leer sin conexión.",
                "Debajo: el título, por dónde vas y el botón para continuar.",
            )
            tip("Si no se sabe cuántos capítulos tiene la obra (por ejemplo, porque aún no tiene fuente), no se pone «por leer»: no se sabe, que no es lo mismo que 0.")
            image("biblioteca", "Biblioteca en cuadrícula (obras de ejemplo).")
        }
        topic(
            "filtros", "Búsqueda y filtros", "Por título o alias, estado, formato, género, publicación, pendientes, descargas y valoración",
            revision = 3,
            changes = "Nuevo filtro «Tu valoración»: valoradas, sin valorar o por nota.",
        ) {
            p("La búsqueda encuentra la obra por su título, por sus títulos alternativos (los de MyAnimeList y los de sus fuentes) y por los alias que le hayas puesto. Da igual las tildes y las mayúsculas.")
            steps(
                "Arriba: estado (con cuántas obras hay en cada uno) y formato (Manga, Manhwa, Manhua u Otros, el mismo que se ve en la tarjeta).",
                "«Más filtros»: géneros (las que tienen todos los elegidos), estado de publicación, capítulos pendientes (con pendientes, al día o sin datos), descargas (con o sin capítulos descargados) y tu valoración (valoradas, sin valorar, 9 o más, 8 o más, 7 o más, 5 o más o menos de 5).",
                "Los filtros puestos se ven debajo de «Más filtros», cada uno con su X para quitarlo.",
                "«Quitar filtros» los quita todos; la búsqueda y el orden se quedan como estaban.",
            )
            p("El filtro de valoración usa tu valoración en Shiori, no la de MyAnimeList. Una obra sin valorar no entra en «menos de 5»: sin valorar no es una nota baja.")
            tip("Filtrar no busca nada en internet: usa lo guardado en el teléfono. Y los filtros +18 y de calidad de Explorar nunca esconden obras de tu Biblioteca.")
            image("biblioteca-filtros", "«Más filtros» con un filtro elegido (obras de ejemplo).")
            go(LIBRARY)
        }
        topic(
            "orden", "Ordenamiento", "Cómo ordenar tus obras",
            revision = 3,
            changes = "Nuevo criterio «Tu valoración»: mejor o peor valoradas primero, con las sin valorar al final.",
        ) {
            p("En el botón de orden elige el criterio y, debajo, la dirección (por ejemplo, «Título A–Z» o «Título Z–A»):")
            steps(
                "Actividad reciente: las que tienen capítulos nuevos hoy primero; luego lo último leído o cambiado.",
                "Título, Fecha en que se añadió y Última lectura.",
                "Último capítulo conocido: por la fecha del último capítulo en español.",
                "Capítulos pendientes y Progreso (cuánto llevas leído).",
                "Tu valoración: la de Shiori de cada obra (mejor o peor valoradas primero).",
            )
            p("Lo que no se sabe (una obra que nunca has leído, sin datos de capítulos o sin valorar) va siempre al final, en las dos direcciones. Con empate, se ordenan por título.")
            p("El orden elegido se recuerda y va en las copias de seguridad. El orden de las secciones de estado (por ejemplo, poner Plan para leer antes que Leyendo) se cambia aparte, en Ajustes › Biblioteca › Orden de las secciones.")
            go(SETTINGS_LIBRARY)
        }
        topic(
            "historial", "Historial", "Lo que has leído, por días",
            revision = 2,
            changes = "Ahora se puede buscar y filtrar, y «Leído» sale del registro de capítulos leídos. El Resumen tiene su propio tema.",
        ) {
            p("En Biblioteca › Historial ves lo leído por días (Hoy, Ayer y las fechas anteriores), también sin conexión. Cada fila es una obra de ese día con su último capítulo, por qué página ibas o «Leído», el formato y la hora; «y N capítulos más» si abriste varios.")
            steps(
                "Toca la fila para seguir leyendo ese capítulo, o la portada para abrir la ficha.",
                "Busca por el título, un título alternativo o un alias tuyo.",
                "Filtra: Todo, Terminados o A medias.",
                "La X quita esa fila; «Borrar todo» vacía la lista.",
            )
            p("«Leído» aparece cuando el capítulo consta como leído (según el criterio de Ajustes › Lector, o si lo marcaste a mano). Llegar a la última página no basta si tu criterio pide otra cosa: entonces verás la página.")
            tip("Borrar el historial solo borra esta lista: se conservan el progreso, los capítulos leídos, los marcadores, las notas, las descargas, la Biblioteca y el Resumen.")
            image("historial", "Historial con búsqueda y filtros (obras de ejemplo).")
            go(LIBRARY)
        }
        topic(
            "resumen", "Resumen", "Tu biblioteca en números y accesos a cada grupo",
            revision = 2,
            changes = "Cuenta también las obras valoradas, su media y las que están sin valorar.",
        ) {
            p("Biblioteca › Resumen cuenta lo guardado en el teléfono, sin conexión. Cada obra cuenta una vez aunque la leas en varias fuentes o esté vinculada a MyAnimeList.")
            steps(
                "Tu biblioteca: capítulos por leer (y en cuántas obras), obras al día, obras sin dato (no se sabe su último capítulo; no cuentan como 0), lo descargado, con lo que ocupa, y las obras valoradas (con su media) y sin valorar (no cuentan en la media).",
                "Capítulos leídos, tiempo leyendo, días leyendo, rachas y qué parte de lo que empiezas terminas.",
                "Mapa de actividad del último año: toca un día para ver cuánto leíste.",
                "Por estado, por formato y géneros favoritos: el formato es el mismo que el de las tarjetas.",
            )
            p("Toca un dato para ver esas obras: los pendientes, las valoradas o sin valorar, un estado, un formato o un género abren la Biblioteca con ese filtro puesto (quítalo con «Quitar filtros»); lo descargado abre Descargas.")
            tip("Lo descargado no incluye la caché temporal de imágenes ni lo que está en cola o con error.")
            image("resumen", "Resumen (obras de ejemplo).")
            go(LIBRARY)
        }
        topic("valoracion-rapida", "Valoración rápida", "Una nota de 1 a 10 desde la ficha") {
            p("En la ficha de la obra, toca «Sin valorar en Shiori · Valorar» (o tu nota, si ya la tiene). En la pestaña «Rápida»:")
            steps(
                "Mueve el deslizador o usa − y +: va de 1 a 10 en medios puntos (7, 7,5, 8…).",
                "Pulsa «Guardar». La nota sale al momento en la ficha, en la tarjeta de la Biblioteca y en el Resumen.",
                "Para cambiarla, elige otra y guarda. «Quitar» la borra (pide confirmación) y la obra vuelve a «Sin valorar».",
            )
            p("No hace falta terminar la obra para valorarla, ni tener cuenta ni conexión. «Sin valorar» no es un 0: no cuenta en la media ni como nota baja.")
            image("ficha-valoracion-rapida", "Valoración rápida (obra de ejemplo).")
        }
        topic("valoracion-avanzada", "Valoración avanzada", "Siete criterios con su peso y el desglose") {
            p("En la misma hoja, pestaña «Avanzada», puntúa cada criterio de 1 a 10 en medios puntos. La nota es la media con el peso de cada uno:")
            steps(
                "Historia 25 %, Personajes 20 %, Desarrollo narrativo 15 %, Arte 15 %, Construcción del mundo 10 %, Ritmo 10 % e Impacto emocional 5 % (los pesos originales; se pueden cambiar).",
                "Debajo, el desglose: cada criterio, su puntuación, su peso y lo que aporta, y la nota final, con hasta dos decimales (por ejemplo, 8,58).",
                "Un criterio sin puntuar no cuenta como 0: mientras falte alguno, la valoración es un borrador («Borrador: falta Arte») y no da nota. Se puede guardar y completar otro día.",
                "«Quitar» junto a un criterio lo deja sin puntuar; «Quitar» abajo borra la avanzada entera (pide confirmación).",
            )
            p("Si una obra tiene rápida y avanzada, arriba eliges cuál es la principal: esa es la que usan la Biblioteca, el orden, los filtros y el Resumen. Nunca se suman ni se promedian. Si la principal no tiene nota (por ejemplo, la avanzada es un borrador), se usa la otra, y la hoja lo explica.")
            image("ficha-valoracion", "Valoración avanzada con sus criterios (obra de ejemplo).")
        }
        topic("valoracion-pesos", "Pesos de la valoración avanzada", "Cambiarlos, restablecerlos y recalcular") {
            p("Los pesos se cambian en Ajustes › Biblioteca › Pesos de la valoración avanzada, o con «Pesos…» en la hoja de valoración.")
            steps(
                "Cambia cada peso con − y + o con su deslizador. Un criterio con peso 0 no cuenta.",
                "Deben sumar exactamente 100 %: si no, se indica cuánto falta o sobra y «Guardar» no se activa.",
                "Desde la hoja de una obra, se ve cómo quedaría su nota con los pesos nuevos.",
                "«Restablecer los originales» vuelve a 25/20/15/15/10/10/5.",
            )
            p("Cada valoración avanzada guarda los pesos con los que la hiciste: cambiar los pesos generales no cambia las ya guardadas. Solo se usan en las nuevas. Para recalcular una obra con los pesos actuales, abre su hoja y pulsa «Usar los pesos actuales en esta obra».")
            image("valoracion-pesos", "Pesos que suman 100 y su efecto en la nota (ejemplo).")
            go(SETTINGS_LIBRARY)
        }
        topic("valoracion-mal", "Shiori y MyAnimeList: diferencias", "Tu nota en Shiori no es la de MyAnimeList") {
            steps(
                "Tu valoración en Shiori: la que pones en la ficha. Solo está en el teléfono y en tus copias de seguridad; no se envía a ningún sitio.",
                "Tu valoración en MyAnimeList: si tienes cuenta conectada y la obra vinculada, la ficha la muestra aparte («Tu nota en MyAnimeList: 7/10»). Shiori nunca la cambia ni la copia a la de Shiori.",
                "La puntuación de la comunidad de MyAnimeList no se usa como tu valoración.",
            )
            p("Si cambias la fuente de la obra o la vinculas a otra ficha, tu valoración se queda: es de la obra, no de la fuente. Tampoco se pierde al quitar la obra de la Biblioteca o de tu lista de MyAnimeList.")
        }
        topic("resenas", "Reseñas", "Escribir, cambiar y borrar tu reseña") {
            steps(
                "En la ficha, pulsa «Sin reseña · Escribir una reseña» (debajo de tu valoración).",
                "Escribe el texto; el título es opcional. Marca «Contiene spoilers» si cuenta algo de la trama.",
                "Pulsa «Guardar». En la ficha verás el título, el texto y las fechas: «Escrita el…» y, si la cambias después, «editada el…».",
                "Para cambiarla, pulsa la reseña, edita y guarda. «Borrar» la quita (pide confirmación) y no toca nada más de la obra.",
            )
            p("Es privada: solo está en el móvil y en tus copias de seguridad, sin cuenta ni conexión, y no se envía a MyAnimeList ni a ningún sitio. Hay una por obra, de la obra y no de la fuente, y no hace falta haberla terminado.")
            image("ficha-resena", "Escribir una reseña (obra y texto de ejemplo).")
        }
        topic("resenas-spoilers", "Spoilers en reseñas", "Ocultar lo que cuenta la trama") {
            p("Si marcas «Contiene spoilers», la ficha muestra «Tu reseña (con spoilers)» y oculta el título y el texto, porque el título también puede contar algo. Aparecen al pulsar «Mostrar» y se vuelven a ocultar al salir de la ficha.")
            p("Puedes marcarlo o desmarcarlo cuando quieras desde el editor de la reseña.")
            image("resena-spoiler", "Reseña con spoilers oculta (ejemplo).")
        }
        topic("quitar-obra", "Quitar de Shiori, de MyAnimeList o de los dos", "Qué se quita y qué se conserva") {
            steps(
                "En la ficha, pulsa el botón de su estado y «Quitar…».",
                "Elige: «Solo de Shiori», «Solo de MyAnimeList» o «De los dos». Las opciones de MyAnimeList solo salen con la cuenta conectada y la obra en tu lista.",
                "Antes de confirmar, la ventana dice qué se quita y qué se conserva. Pulsa «Quitar».",
            )
            p("Solo de Shiori: sale de tu Biblioteca y se conserva todo lo tuyo. En MyAnimeList no cambia nada, y «Importar mi lista» no la vuelve a traer: la añades tú cuando quieras.")
            p("Solo de MyAnimeList: se borra su entrada de tu lista de allí (estado, capítulos leídos y tu nota de MyAnimeList). En Shiori no cambia nada, y la sincronización no la vuelve a añadir a tu lista.")
            p("MyAnimeList necesita conexión. Si falla, Shiori no lo da por hecho: dice qué se hizo y qué no («Hecho solo en parte»), con «Reintentar MyAnimeList» y «Volver a añadir a Shiori».")
            image("quitar-obra", "Quitar una obra: lo que se conserva (obra de ejemplo).")
            image("quitar-parcial", "MyAnimeList falló: qué se hizo y cómo reintentarlo (ejemplo).")
        }
        topic("borrar-datos", "Borrar todos tus datos de una obra", "Solo si lo pides, con doble confirmación") {
            p("Quitar una obra no borra tus datos. Para borrarlos de verdad, al quitarla de Shiori marca «Borrar también todos mis datos de esta obra». Sale la lista de lo que se borrará: progreso, historial, capítulos leídos de tus estadísticas, valoración, reseña, marcadores, notas, descargas y su descarga automática.")
            p("Pulsa «Continuar» y confirma otra vez con «Borrar todo». Solo afecta a esa obra. Se conservan su identidad y su vínculo con MyAnimeList (sin enviar nada) por si vuelves a ella. Si la vuelves a añadir, empieza limpia: no reaparece nada de lo borrado, tampoco los capítulos que MyAnimeList ya tenía como leídos; lo que leas allí después sí se trae.")
            warn("No se puede deshacer, salvo restaurando una copia de seguridad anterior.")
            image("quitar-borrar", "Borrar todos los datos de una obra: la lista antes de confirmar (ejemplo).")
        }
        topic("progreso", "Progreso", "Capítulos leídos y por dónde vas") {
            p("Shiori guarda el capítulo, la página y la posición dentro de la página. En la ficha, cada capítulo muestra si está leído o por qué página vas.")
            steps(
                "Mantén pulsado un capítulo para marcarlo como leído o no leído, o «Marcar anteriores como leídos».",
                "El botón «Continuar» abre el siguiente capítulo o por donde ibas.",
                "«Ir al capítulo actual» te lleva a él en la lista sin abrir el lector.",
            )
            tip("Releer un capítulo nunca lo desmarca.")
        }
        topic("actualizar", "Actualización de capítulos", "Buscar capítulos nuevos") {
            p("Shiori revisa tus obras cada pocas horas en segundo plano. Para hacerlo ya, desliza hacia abajo en la Biblioteca o en el Calendario: verás «N de M obras», con botón Cancelar.")
            p("Las obras con capítulos nuevos llevan la etiqueta «NUEVO · N» hasta la medianoche.")
            go(LIBRARY)
        }
    }

    private fun sources() = category("fuentes", "Fuentes y comparaciones", "De dónde lees cada obra", TutorialIcon.SOURCES) {
        topic("sin-fuente", "Obras sin fuente", "Qué significa y cómo solucionarlo") {
            p("Una obra «Sin fuente» está en tu Biblioteca (por ejemplo, importada de MyAnimeList) pero aún no tiene de dónde leerse. No pierde nada.")
            steps(
                "Pulsa «Buscar dónde leer» en la tarjeta o abre su ficha.",
                "En la ficha, «Buscar en mis extensiones» o «Buscar en otras fuentes» prueba todos sus títulos conocidos.",
                "Elige la fuente que quieras.",
            )
        }
        topic("buscar", "Buscar proveedores", "Encontrar la obra en otras fuentes") {
            p("Desde la ficha, el botón de flechas o «Comparar con otras fuentes» busca la obra en tus demás fuentes. Cada candidata se comprueba sola (de 3 en 3): «Comprobando…», sus capítulos, último capítulo y huecos, o «Error»/«Sin respuesta» con reintento.")
            image("ficha", "Ficha de una obra de ejemplo.")
        }
        topic("comparar", "Comparar capítulos", "Ver qué fuente tiene más") {
            p("La comparación muestra, por fuente, los capítulos de la historia, el último, los huecos y los extras. «Fuentes de esta obra» compara las ya vinculadas sin repetir la búsqueda.")
        }
        topic("recomendada", "Recomendada y Mejor comprobada", "Cómo se elige la mejor fuente") {
            p("La mejor candidata se marca «Recomendada» (o «Mejor comprobada» si faltan por comprobar), con el motivo. El orden de criterios es: tiene tu siguiente capítulo, misma edición, más capítulos, último capítulo, menos huecos, menos fallos y rapidez.")
            p("Nunca se cambia de fuente sola: siempre decides tú.")
        }
        topic("novelas", "Novelas y adaptaciones", "Por qué una novela nunca se recomienda") {
            p("Una novela (texto) y su adaptación a manhwa son obras distintas para leer. Las novelas y formatos incompatibles nunca se recomiendan: se ven atenuadas con el motivo.")
            p("Los capítulos de novela marcados en su título tampoco cuentan como capítulos.")
        }
        topic("confirmar", "Confirmar o rechazar referencias", "«Sí es esta obra» / «No es»") {
            p("Si una fuente vinculada no es la obra (o lo es aunque no lo parezca), dilo con «Sí es esta obra» o «No es». Una fuente vinculada por error se puede separar sin borrar nada.")
            p("Tus correcciones se guardan y van en las copias de seguridad.")
        }
        topic("cambiar", "Cambiar de proveedor", "Pasar la obra a otra fuente") {
            steps(
                "En la ficha, busca o compara fuentes.",
                "Elige la fuente nueva.",
                "La obra pasa a ella con su estado, capítulos leídos y vínculo con MyAnimeList.",
            )
        }
        topic("identidad", "Conservar progreso e identidad", "Qué se mantiene al cambiar de fuente") {
            p("Cada obra tiene un identificador de Shiori que no cambia al cambiar de fuente, quitar una extensión, desconectar MyAnimeList o cambiar su título.")
            p("Al cambiar de fuente, el progreso, el historial y las descargas de la anterior se conservan, y en la nueva se marcan los capítulos que coinciden con seguridad. Nada se une solo.")
            p("La ficha › Información técnica muestra el identificador, el número de MyAnimeList y las referencias de cada proveedor, con botón para copiarlos.")
        }
        topic("clasificar", "Clasificar capítulos y avisos", "Qué cuenta como capítulo") {
            p("Cada entrada se clasifica: historia, intermedios, partes, extras, especiales, avisos, comunicados, reseñas, publicidad, repetidos o sin clasificar. Los avisos y reseñas no cuentan como capítulos, ni como nuevos, ni como leídos.")
            p("Si una entrada está mal clasificada, mantenla pulsada en la ficha y usa «Corregir clasificación…».")
        }
        topic("diagnostico", "Diagnóstico de capítulos", "Comparar lo que da cada fuente") {
            p("En la ficha › Información técnica, el diagnóstico de capítulos compara lo que devuelve cada fuente con lo que muestra Shiori: fuente activa, otras fuentes con la obra, candidatas, sin resultados, con error y sin respuesta. Solo lee; el texto se puede copiar.")
        }
    }

    private fun reader() = category("lector", "Lector", "Leer cómodo y sin perder el sitio", TutorialIcon.READER) {
        topic("modos", "Lectura horizontal y vertical", "Páginas o scroll continuo") {
            steps(
                "Páginas de derecha a izquierda (manga).",
                "Páginas de izquierda a derecha.",
                "Scroll vertical continuo (manhwa y manhua).",
                "Automático: según el formato comprobado de la obra; si no se sabe, por la forma de sus páginas y, si no, por su idioma original.",
            )
            p("Cámbialo en el lector con el botón de Modo de lectura. Con «Automático» elegido, ese menú dice por qué ha elegido lo que ha elegido (por ejemplo, «la obra es un manga»).")
            p("El modo se guarda para la obra que lees; el de serie se elige en Ajustes › Lector.")
            image("lector", "Lector vertical (páginas de ejemplo).")
            go(SETTINGS_READER)
        }
        topic("gestos", "Gestos", "Tocar, deslizar y ampliar") {
            steps(
                "Toca el centro para mostrar u ocultar los controles.",
                "Por páginas: toca el lado hacia el que avanzas (izquierda en manga, derecha de izquierda a derecha) o desliza. El otro lado retrocede.",
                "Por páginas: amplía con dos dedos o con doble toque. Con zoom, deslizar mueve la vista; para pasar de página, desliza desde el borde de la imagen.",
                "Vertical: desliza para avanzar. Amplía con dos dedos (hasta 3 veces).",
            )
            p("Un toque o un deslizamiento en el borde nunca cambia de capítulo: al final llegas a la tarjeta de fin y desde ella eliges.")
        }
        topic(
            "zoom", "Zoom", "Ampliar una página o una tira larga",
            revision = 2,
            changes = "«Quitar zoom» ya está también en los modos de páginas y en doble página, y con zoom solo se cambia de página con un deslizamiento largo desde el borde de la imagen.",
        ) {
            p("En todos los modos: pellizca con dos dedos sobre lo que quieras ver más grande. En los modos de páginas también vale el doble toque.")
            steps(
                "Ampliada, mueve la vista con un dedo.",
                "Vertical: al llegar arriba o abajo de lo ampliado sigues avanzando por el capítulo.",
                "Por páginas (y doble página): mientras quede imagen por ver, deslizar solo mueve la vista; nunca cambia de página por accidente.",
                "Por páginas: para pasar de página sin quitar el zoom, lleva la vista al borde de la imagen y desliza otra vez con decisión hacia el lado de la lectura. En la última página llegas a la tarjeta de fin, nunca a otro capítulo.",
                "Para volver a la vista normal, aleja con dos dedos o pulsa «Quitar zoom» abajo a la derecha. Sale aunque los controles estén ocultos y no cambia ni la página ni el progreso.",
            )
            p("Al pasar de página el zoom de la página que dejas se quita. Al cambiar de capítulo o de modo se vuelve a la vista normal.")
            p("En vertical, con zoom el capítulo solo cuenta como visto hasta el final cuando ves el borde inferior de su última página en la vista ampliada.")
            tip("El zoom amplía la imagen tal como ya se ve, sin volver a descargarla. Una página más ancha que la pantalla puede verse algo menos nítida al ampliarla.")
            image("lector-zoom", "Lectura vertical ampliada, con «Quitar zoom» (páginas de ejemplo).")
        }
        topic("doble-pagina", "Doble página", "Dos páginas a la vez en los modos de páginas") {
            steps(
                "Una página: como siempre.",
                "Dos páginas en horizontal: dos a la vez solo con el móvil girado.",
                "Dos páginas siempre.",
            )
            p("La portada va sola, una página ancha (una doble ya unida) va sola y, si sobra una al final, también. De derecha a izquierda, la primera página del par va a la derecha.")
            p("Se elige en Ajustes del lector (menú del Modo de lectura). Solo se aplica a los modos de páginas, no al vertical.")
            image("lector-doble", "Dos páginas a la vez, de derecha a izquierda (páginas de ejemplo).")
        }
        topic("ajustes", "Ajustes del lector", "Ajuste, orientación, brillo y pantalla completa") {
            p("En el lector, menú del Modo de lectura › Ajustes del lector…:")
            steps(
                "Ajuste de la página (modos de páginas): a la pantalla, al ancho, al alto o tamaño original. Nunca se deforma.",
                "Orientación: automática (la del móvil), vertical u horizontal. Solo mientras el lector está abierto.",
                "Brillo: el del sistema o uno propio con su barra. Solo en el lector; el brillo del móvil no cambia.",
                "Pantalla completa: las barras del sistema se ven con el menú del lector o están siempre ocultas (desliza desde el borde para verlas).",
            )
            p("Arriba eliges dónde se guarda cada cambio: «Solo esta obra», «Todas las obras» o «Solo ahora» (mientras el lector siga abierto). Cada ajuste dice de dónde sale su valor y se puede quitar para volver al siguiente nivel. Brillo y pantalla completa no se guardan por obra.")
            p("Los valores para todas las obras también están en Ajustes › Lector. Van en las copias de seguridad.")
            image("lector-ajustes", "Ajustes del lector (datos de ejemplo).")
            go(SETTINGS_READER)
        }
        topic("controles", "Controles", "La barra superior y la inferior") {
            p("Arriba: Atrás, título y capítulo, Capítulos, marcador de la página, Pantalla completa (esconde las barras) y el menú del Modo de lectura, con «Marcadores y notas…», «Ajustes del lector…» y «Calidad de esta página».")
            p("Abajo: Capítulo anterior, número de página, Capítulo siguiente y la barra para saltar a una página.")
        }
        topic("final", "Final del capítulo", "La tarjeta de fin") {
            p("Tras la última página aparece la tarjeta «Fin del capítulo»: en vertical, debajo de la última imagen; por páginas, como una página más, sin taparla (un toque hacia atrás vuelve a la última).")
            steps(
                "Si el capítulo ya consta como leído, lo dice; si no, ofrece «Marcar como leído».",
                "Dice cómo está el siguiente capítulo: descargado, precargado, precargándose o si se cargará al abrirlo, y ofrece «Siguiente capítulo».",
                "Si no hay más, dice si estás al día o si la obra está finalizada (solo si la fuente lo dice).",
                "También ofrece «Capítulo anterior» y «Volver a la ficha».",
            )
            image("lector-fin", "Tarjeta de fin en la lectura vertical (datos de ejemplo).")
        }
        topic("marcadores", "Marcadores", "Guardar una página para volver a ella") {
            steps(
                "En el lector, toca el icono del marcador de la barra superior: guarda la página que ves (en vertical, también la altura dentro de la página).",
                "Tócalo otra vez en esa página para quitarlo.",
                "Menú del Modo de lectura › Marcadores y notas… muestra la lista: toca uno para abrirlo en su página.",
            )
            p("En la ficha de la obra, «Marcadores y notas» aparece cuando hay alguno. Cada marcador puede llevar una nota, se edita y se borra uno a uno.")
            p("Un marcador se queda en la fuente donde lo creaste: si lees la obra en otra fuente, se abre en la suya. Crear o abrir un marcador no marca nada como leído ni cambia el progreso.")
            image("lector-marcadores", "Marcadores y notas con un marcador de ejemplo.")
        }
        topic("notas", "Notas de capítulo", "Apuntes privados") {
            p("En Marcadores y notas…, «Nota del capítulo» escribe o cambia la nota del capítulo abierto; dejarla vacía la borra. En la ficha se ven todas las notas de la obra.")
            p("Son texto privado, de hasta 4000 caracteres, solo en tu móvil y en tus copias de seguridad. No se envían a MyAnimeList ni a ninguna fuente.")
        }
        topic("ordenar", "Ordenar y localizar capítulos", "En la ficha") {
            p("En la ficha, el botón de orden cambia entre «del 1 al último» y «del último al 1» (se recuerda por obra; admite decimales, especiales y volúmenes). «Ir al capítulo actual» te lleva a él.")
        }
        topic("selector", "Selector de capítulos", "Saltar de capítulo sin salir del lector") {
            p("En el lector, el botón Capítulos abre la lista con el actual resaltado, búsqueda por número o nombre, y marcas de leídos y descargados. Sin conexión, solo se ven los descargados.")
        }
        topic("finalizacion", "Modos de finalización", "Cuándo un capítulo cuenta como leído") {
            p("En Ajustes › Lector › Marcar capítulos como leídos:")
            steps(
                "Automático: al llegar al final leyendo, o al pulsar «Siguiente» después de ver la última página. Sin tiempo mínimo. Si saltas al final de golpe, el lector ofrece marcarlo.",
                "Preguntar si salto al final: igual, pero si llegas de un salto te pregunta.",
                "Manual: nunca se marca solo; el lector ofrece marcarlo.",
            )
            p("Si alguna página no cargó, nunca se da por leído solo: se avisa y decides tú. El registro se guarda en el móvil antes de cambiar de capítulo y no depende de MyAnimeList.")
            go(SETTINGS_READER)
        }
        topic("posicion", "Restauración de la posición", "Volver exactamente donde estabas") {
            p("Shiori guarda capítulo, página y altura dentro de la página. Si sales a mitad de un capítulo (o Android cierra la app en segundo plano), vuelves al mismo sitio.")
            p("Al terminar un capítulo, queda guardado en su final: «Continuar» abre el siguiente.")
        }
        topic("precarga", "Precarga", "El siguiente capítulo, listo antes de llegar") {
            p("En Ajustes › Lector › Precargar capítulos siguientes eliges Desactivada, el siguiente (recomendado) o los 2 siguientes. «Precargar solo con Wi-Fi» está activado de serie: con datos móviles solo se carga lo que lees.")
            p("Empieza en cuanto ves la primera imagen del capítulo: primero prepara las primeras páginas del siguiente y, desde la mitad del capítulo, el resto. Siempre después de la página que estás viendo, de una en una y sin repetir nada. Si una imagen falla, la salta; tras varias seguidas se detiene y lo explica el diagnóstico de la página.")
            p("La precarga es temporal (caché), no una descarga.")
        }
        topic("cache", "Caché", "Espacio temporal de imágenes") {
            p("La caché temporal de imágenes guarda lo leído y precargado para no volver a pedirlo. Su tamaño (de 150 MB a 1 GB) se elige en Ajustes › Lector › Caché temporal de imágenes y se aplica al volver a abrir la app.")
            p("Es aparte de las descargas, que nunca se borran solas. En Ajustes › Almacenamiento puedes borrarla.")
            go(SETTINGS_READER)
        }
        topic("errores", "Recuperación de errores", "Una página que no carga") {
            steps(
                "Pulsa «Reintentar página»: se vuelve a pedir sin caché.",
                "Si sigue fallando, Shiori vuelve a pedir a la fuente la lista de páginas y usa la dirección nueva.",
                "«Diagnóstico» explica el motivo.",
            )
            p("Nunca se reintenta solo en bucle.")
        }
        topic("alternativa", "Buscar alternativa", "Leer ese capítulo en otra fuente") {
            p("Si un capítulo o una página no carga, «Buscar alternativa» busca el mismo número y parte en las otras fuentes vinculadas a la obra y lo abre desde ahí, sin cambiar la fuente activa.")
            p("Lo que leas así cuenta para la misma obra: el capítulo de tu fuente activa también queda leído.")
        }
        topic("ampliar", "Ampliar búsqueda", "Cuando no hay alternativa en tus fuentes") {
            p("Si no la encuentra, dice cuántas fuentes y candidatas revisó y ofrece «Ampliar búsqueda»: busca en otras fuentes por el título, con límites. Lo encontrado así no se vincula solo.")
        }
    }

    private fun downloads() = category("descargas", "Descargas", "Leer sin conexión", TutorialIcon.DOWNLOADS) {
        topic("individual", "Descargar capítulos individuales", "Uno a uno desde la ficha") {
            p("En la ficha, pulsa el icono de descarga de un capítulo. Tócalo de nuevo mientras está en cola para cancelarlo. Si falla, al tocarlo verás el motivo y «Reintentar ahora».")
        }
        topic("varios", "Descargar varios capítulos", "Los siguientes, los no leídos o todos") {
            steps(
                "Abre la ficha de la obra.",
                "Pulsa «Descargar varios».",
                "Elige: los 5 siguientes, los 10 siguientes, los no leídos o todos.",
            )
            p("Se ponen en cola y avanzan en Descargas. Cada capítulo se guarda comprimido (un archivo .cbz) dentro de Shiori.")
        }
        topic("automatica", "Descarga automática por obra", "Que se descarguen solos") {
            steps(
                "En la ficha, pulsa el botón de descarga automática (descarga en círculo), junto a Orden.",
                "Activada se ve rellena y en el color principal.",
                "Desde entonces, lo publicado se pone en cola solo en cada revisión.",
            )
            image("descargas", "Descargas con una obra automática.")
            go(SETTINGS_AUTO_DOWNLOADS)
        }
        topic("modalidades", "Obra completa y Capítulos pendientes", "Qué se descarga") {
            steps(
                "Obra completa: todos los capítulos de la historia, también los que ya leíste.",
                "Capítulos pendientes: solo los que aún no has terminado. Los leídos no se descargan.",
            )
            p("La modalidad general se elige en Ajustes › Descargas automáticas. Al activar la descarga automática de una obra puedes elegir otra solo para esa obra: la general y las demás obras no cambian.")
            p("Nunca se descargan avisos, anuncios, reseñas, capítulos de novela ni repetidos, ni lo que borraste a mano (salvo que al activarla pidas recuperarlo).")
        }
        topic("vista-previa", "Leer la vista previa al activar", "Qué significa cada número") {
            p("Antes de activar la descarga automática, Shiori dice cuántos capítulos pondrá en cola y de dónde sale el número. Cada capítulo cuenta una sola vez, en el primer apartado que le toca:")
            steps(
                "Capítulos de la historia en la fuente: el total, sin avisos ni repetidos.",
                "Ya descargados y Ya en la cola: no se piden otra vez.",
                "Ya leídos: solo con «Capítulos pendientes»; con «Obra completa» se descargan.",
                "Borrados por ti: los que borraste y no se vuelven a bajar solos.",
                "Se pondrán en cola: lo que queda. Es exactamente lo que se pondrá en cola al pulsar Activar.",
            )
            p("Si cambias la modalidad o la casilla de recuperar lo borrado, los números se recalculan al momento.")
        }
        topic("red", "Wi-Fi y datos móviles", "Cuándo se descarga") {
            p("Con «Solo Wi-Fi» (Ajustes › Descargas automáticas), una descarga automática nunca usa datos móviles: espera al Wi-Fi y, si se pierde a mitad, se pausa sin dejar nada a medias. Las descargas manuales sí usan datos, porque las pides tú.")
            p("Con menos de 300 MB libres se pausa todo y se reanuda al liberar espacio.")
        }
        topic("cola", "Cola de descargas", "Estados y acciones") {
            p("En Descargas (Biblioteca › Descargas o Ajustes › Descargas) se ve la cola: pendiente, descargando, en pausa, pausada por conexión o espacio, completada y error, con la marca «Automática». «Reintentar fallidas» vuelve a intentar los errores; tocar uno que falló muestra su motivo.")
            p("Arriba, una tarjeta resume la descarga en curso igual que el aviso de Android: capítulos completados del total pedido, porcentaje, el capítulo que se está bajando y los botones Pausar o Reanudar y Cancelar.")
            go(DOWNLOADS)
        }
        topic("avisos", "Avisos de progreso", "Ver cómo avanza sin abrir Shiori") {
            p("Mientras descarga, Shiori muestra un único aviso silencioso que se va actualizando: la obra (o cuántas obras), «37 de 200 capítulos · 18,5 %», una barra y el capítulo en curso. El porcentaje es de capítulos terminados, no de megas.")
            p("Al terminar se quita y llega un resumen. Si algo falló, el aviso dice la obra, el capítulo y el motivo (con varios fallos, una lista breve). Tocar el aviso abre Descargas; el de error, en el capítulo que falló.")
            steps(
                "Abre Descargas y toca «Avisos de las descargas».",
                "Mostrar el progreso, Avisar al terminar y Avisar de errores vienen activados.",
                "Sonido al terminar viene desactivado.",
            )
            p("Son aparte de los avisos de capítulos nuevos: desactivar uno no desactiva el otro. Si Android no permite los avisos de Shiori, las descargas siguen igual y el progreso se ve en Descargas.")
            go(DOWNLOADS)
        }
        topic("errores", "Descargas con error", "Por qué no se completó un capítulo") {
            p("Un capítulo solo cuenta como descargado si llegaron todas sus imágenes. Si falta alguna, queda «con error» y no se guarda incompleto: los demás capítulos y tu progreso no se tocan, y la cola sigue con el resto.")
            p("Toca el capítulo en Descargas (o el icono rojo en la ficha) para ver el motivo: imágenes no disponibles en la fuente (y qué páginas), conexión, tiempo de espera, error del servidor, restricción de la fuente, archivo que no es una imagen o almacenamiento. Si la fuente dio un código (como HTTP 404), también se muestra.")
            steps(
                "Abre Descargas (o toca el aviso de error: lleva al capítulo y lo señala).",
                "Toca el capítulo con error para ver el detalle.",
                "Pulsa «Reintentar ahora», o «Reintentar fallidas» para todos.",
            )
            p("Lo que ya se bajó se guarda aparte (como mucho 150 MB y una semana) y se aprovecha al reintentar. Si el motivo es que la fuente no tiene esas imágenes, probar otra fuente para ese capítulo es decisión tuya: Shiori no cambia de fuente sola.")
            go(DOWNLOADS)
        }
        topic("reintentos", "Reintentos automáticos", "Cuándo se vuelve a intentar sola") {
            p("Si un capítulo de una obra con descarga automática no se completa, Shiori lo vuelve a intentar sola, con esperas cada vez más largas y un número limitado de veces: por ejemplo, si faltan imágenes, al cabo de 1, 3, 6, 12 y 24 horas (5 veces como mucho). Antes de cada intento vuelve a pedir la lista de páginas.")
            p("Descargas dice cuándo será el siguiente («Se volverá a intentar sola hoy a las 18:40 (reintento 2 de 5)») o que ya no se reintentará sola. Si un reintento vuelve a fallar no llega otro aviso igual; sí avisa cuando se agotan.")
            p("No se reintenta lo que pediste tú a mano (lo reintentas tú cuando quieras), ni lo que cancelaste, ni las obras a las que quitaste la descarga automática.")
        }
        topic("pausar", "Pausar, reanudar y cancelar", "Desde el aviso o desde Descargas") {
            p("Pausar deja en pausa toda la cola, también lo que se añada después, hasta que toques Reanudar, aunque cierres Shiori o reinicies el móvil. El capítulo que estaba a medias vuelve a empezar al reanudar; los terminados no se tocan. Pausar no desactiva la descarga automática de ninguna obra.")
            p("Cancelar quita de la cola lo pendiente de esa descarga (y lo que falló) y conserva todo lo ya descargado. Como al quitar un capítulo a mano, la descarga automática no vuelve a bajar lo cancelado hasta que lo pidas. Para dejar de descargar una obra en el futuro, desactiva su descarga automática en la ficha.")
        }
        topic("simultaneas", "Descargas simultáneas", "Cuántas cosas se piden a la vez") {
            p("Se baja un capítulo cada vez, en orden, con hasta 3 imágenes a la vez; con el lector abierto, una sola, para que lo que lees vaya primero. Las que pides tú van antes que las automáticas, sin dejarlas paradas.")
            p("Mientras se baja un capítulo se pide ya la lista de páginas del siguiente, y las imágenes que ya estaban en la caché (porque las leíste o precargaste) no se vuelven a pedir. No se fuerzan los límites de las fuentes.")
        }
        topic("offline", "Lectura sin conexión", "Leer lo descargado") {
            p("Lo descargado se guarda comprimido dentro de Shiori (no sale en la galería) y se lee sin internet. Al tocar una obra en Descargas se abre su ficha con «Solo descargados». El progreso es el mismo con o sin conexión.")
        }
        topic("borrar", "Eliminar archivos sin perder progreso", "Liberar espacio") {
            p("Borra un capítulo, una obra o todo desde Descargas o la ficha (con confirmación). Nunca se quita el progreso, los capítulos leídos, el historial, la obra de la Biblioteca ni MyAnimeList: solo los archivos descargados.")
            p("Un capítulo que borras de una obra con descarga automática queda apuntado como «borrado por ti» y no se vuelve a descargar solo. Borrar un capítulo nunca desactiva la descarga automática de la obra.")
        }
        topic("borrar-obra", "Borrar todas las descargas de una obra", "Y qué pasa con su descarga automática") {
            steps(
                "En Descargas, toca la papelera de la obra; o en la ficha, el menú de descargas › «Borrar las descargas de esta obra».",
                "La confirmación dice cuántos capítulos se borran, cuántos se quitan de la cola y cuánto espacio se libera.",
                "Si la obra tiene descarga automática, verás «Desactivar también la descarga automática», marcada de serie.",
            )
            p("Marcada: se desactiva la descarga automática de esa obra y se quita de la cola lo que había pedido. No se descarga nada más hasta que la vuelvas a activar.")
            p("Desmarcada: sigue activada. Lo borrado no vuelve a bajarse solo, pero sí los capítulos que se publiquen después.")
        }
        topic("recuperar", "Recuperar capítulos borrados", "Al volver a activar la descarga automática") {
            steps(
                "En la ficha, pulsa el botón de descarga automática.",
                "Si borraste capítulos de esa obra, verás «Permitir volver a descargar capítulos eliminados», marcada de serie.",
                "Marcada: lo borrado vuelve a ponerse en cola según la modalidad. Desmarcada: sigue sin bajarse.",
            )
            p("Solo afecta a esa obra y solo cuando lo eliges al activarla. Abrir la ficha, reiniciar el móvil, la revisión periódica, actualizar Shiori o restaurar una copia nunca recuperan lo borrado por su cuenta.")
            p("Con «Capítulos pendientes», un capítulo borrado que ya leíste tampoco vuelve: se cuenta en «Ya leídos».")
        }
        topic("borrar-todo", "Borrar todas las descargas de Shiori", "Liberar todo el espacio") {
            p("En Descargas, toca «Borrar todas las descargas» (encima de la cola). La confirmación dice cuántos capítulos y obras se borran, cuánto se libera y cuántas obras con descarga automática tenían algo descargado o en cola.")
            p("«Desactivar también la descarga automática de N obras» viene marcada: se desactiva solo en esas obras; las demás obras con descarga automática no cambian. Desmarcada, siguen activadas y lo borrado no vuelve solo.")
            p("No se borran el progreso, los capítulos leídos, la Biblioteca, el historial, tus preferencias ni la caché temporal de imágenes (esa se vacía aparte en Ajustes › Almacenamiento).")
        }
        topic("precarga", "Descarga frente a precarga", "Permanente o temporal") {
            p("Una descarga es permanente hasta que la borres y sirve para leer sin conexión. La precarga del lector es temporal (caché): adelanta el siguiente capítulo mientras lees y Android puede borrarla.")
        }
    }

    private fun mal() = category("myanimelist", "MyAnimeList y metadatos", "Sincronizar tu lista y completar datos", TutorialIcon.MAL) {
        topic("publico", "Consultas públicas sin cuenta", "Datos de MyAnimeList sin conectar nada") {
            p("Cuando una obra tiene número de MyAnimeList, Shiori consulta sus datos públicos (tipo, títulos, autores, géneros, capítulos y estado) con o sin cuenta. Se guardan 30 días y se ven en la ficha con su fecha.")
            p("Su tipo decide el formato y sus géneros, el +18.")
        }
        topic("conectar", "Conectar y desconectar la cuenta", "Opcional") {
            steps(
                "Ajustes › MyAnimeList › «Conectar con MyAnimeList».",
                "Se abre el navegador: inicia sesión en MyAnimeList y acepta. Shiori nunca ve tu contraseña.",
                "Para desconectar: «Desconectar» (se conservan los vínculos y el progreso importado).",
            )
            p("La sesión se guarda cifrada en el móvil y nunca entra en las copias de seguridad.")
            go(SETTINGS_MAL)
        }
        topic(
            "importar", "Importar la Biblioteca", "Traer tu lista entera",
            revision = 2,
            changes = "Las obras que quitaste de Shiori a propósito ya no se vuelven a traer.",
        ) {
            p("«Importar mi lista» trae toda tu lista (estado, nota de MyAnimeList y capítulos leídos) y busca dónde leer cada obra en MangaDex y tus extensiones, comprobando que sea la misma obra. Las que no se encuentran quedan como «Sin fuente», sin perder nada.")
            p("Las obras que quitaste de Shiori a propósito no se vuelven a traer aunque sigan en tu lista de MyAnimeList; el resultado dice cuántas. Si quieres recuperar una, añádela tú desde su ficha.")
        }
        topic("vincular", "Vincular obras", "Unir una obra con su ficha de MyAnimeList") {
            p("Las obras se vinculan solas cuando hay pruebas (MangaDex o título exacto). Si no, en la ficha puedes vincular a mano por Título, por Número o por Enlace. Nada se vincula por parecido; una coincidencia dudosa se propone y no se envía nada hasta confirmarla.")
        }
        topic(
            "sincronizar", "Sincronización", "Qué se envía y cuándo",
            revision = 2,
            changes = "Una obra que quitas de tu lista de MyAnimeList desde Shiori no se vuelve a añadir sola.",
        ) {
            p("Lo que cambias en Shiori (estado y capítulos leídos) se envía a los pocos segundos. Cada pocas horas se sincroniza en los dos sentidos: gana el lado que cambió y los capítulos leídos solo avanzan.")
            p("En Ajustes › MyAnimeList eliges qué se envía (capítulos y estados), si se trae tu nota de MyAnimeList para verla en la ficha, si se añaden obras nuevas a tu lista y si se traen cambios. Tu valoración y tu reseña de Shiori nunca se envían. «Revisar vínculos» muestra, sin cambiar nada, el estado de tus vínculos.")
            p("Si quitas una obra de tu lista de MyAnimeList desde Shiori, la sincronización no la vuelve a añadir, aunque siga en tu Biblioteca. Vuelve si la añades tú en MyAnimeList o la vinculas otra vez desde la ficha.")
        }
        topic("offline", "Lectura sin conexión", "Lo pendiente se envía después") {
            p("Si lees sin conexión, el progreso se guarda en el móvil primero. Con «enviar lo pendiente al volver la conexión», se envía cuando vuelva internet, aunque la app esté cerrada.")
        }
        topic("mangaupdates", "MangaUpdates y procedencia de los datos", "Datos complementarios") {
            p("MangaUpdates es un catálogo público, sin cuenta. Si lo activas en Ajustes › Calendario y avisos, Shiori consulta el estado de publicación y los capítulos de la obra original, citando la fuente.")
            p("Prioridad de los datos: lo que pongas a mano, MyAnimeList, MangaUpdates y la propia fuente. MangaDex y los proveedores añaden información.")
            go(SETTINGS_CALENDAR)
        }
        topic("discrepancias", "Resolver discrepancias", "Cuando los catálogos no coinciden") {
            p("Si un catálogo dice «terminada» y otro «en publicación» y nada lo aclara, la obra queda «Pendiente de confirmar» y se sigue comprobando. Puedes corregirlo a mano en la ficha › Publicación.")
        }
        topic("limitaciones", "Limitaciones conocidas", "Lo que aún no hace") {
            steps(
                "MyAnimeList no es una fuente de lectura: solo sigue y describe obras.",
                "AniList no se consulta: sus condiciones exigen autorización para apps de listas o seguimiento. Está pendiente.",
                "MangaUpdates solo se usa con una identidad suficiente; si hay varias obras con el mismo título, no se elige ninguna.",
            )
        }
    }

    private fun calendar() = category("calendario", "Calendario y notificaciones", "Cuándo sale cada obra", TutorialIcon.CALENDAR) {
        topic("estados", "Estado personal y de publicación", "Dos cosas distintas") {
            p("Tu estado personal (Leyendo, Pausado…) decide qué obras sigue el Calendario: las de Leyendo y, si lo activas, las pausadas y las de Plan para leer.")
            p("El estado de publicación (en publicación, terminada, hiatus) dice si la obra sigue saliendo. Una obra terminada a la que aún le falta traducción también se sigue.")
            image("calendario", "Calendario con obras de ejemplo.")
            go(CALENDAR)
        }
        topic("original", "Publicación original y traducción", "Qué fechas usa Shiori") {
            p("Shiori usa las fechas de disponibilidad en español que da la fuente (o otra fuente vinculada en español). Nunca la hora a la que Shiori revisó, ni las fechas de la obra original o de otros idiomas.")
            p("Una fecha sin hora (solo el día) se muestra en ese mismo día, en tu zona horaria.")
        }
        topic("marcas", "Fechas confirmadas, habituales, estimadas y provisionales", "Qué significa cada marca") {
            steps(
                "Publicado: ya salió ese día.",
                "Disponible: hoy ha salido un capítulo.",
                "Pendiente: hoy es su día y aún no ha salido.",
                "Manual: lo programaste tú.",
                "Habitual: muchas publicaciones ese día.",
                "Estimada: calculada con menos datos.",
                "Provisional: pocas publicaciones o el día que calculaba una versión anterior.",
            )
            p("Con las flechas cambias de semana; «Hoy» vuelve a la actual. Lo que ya salió se ve como publicado y lo que viene, como previsión.")
        }
        topic("sin-dia", "Obras sin día fijo", "Cuando no hay patrón") {
            p("Una sola publicación no es un patrón. Sin datos suficientes, la obra queda «Sin día fijo» en la pestaña Otros, con el motivo.")
            p("En la ficha › Publicación, «Revisar programación» (o «Ampliar búsqueda de fechas») consulta otras fuentes vinculadas y muestra qué fuentes se revisaron, cuáles faltan y qué fechas se encontraron.")
            image("ficha-publicacion", "Ficha › Publicación.")
        }
        topic("manual", "Programación manual", "Fijar tú el día") {
            steps(
                "Abre la ficha › Publicación.",
                "Pulsa «Programar a mano» y elige frecuencia y día.",
                "La obra sale ese día con la marca «Manual». Las detecciones automáticas no la cambian.",
            )
        }
        topic("frecuencia", "Frecuencias de revisión", "Cada cuánto se comprueba") {
            p("Las obras se revisan cada pocas horas. El día previsto, en Ajustes › Calendario y avisos › Frecuencia el día previsto, eliges revisar cada hora, cada pocas horas (de serie) o igual que los demás días.")
            p("Actualizar la Biblioteca a mano revisa todas las obras.")
            go(SETTINGS_CALENDAR)
        }
        topic("preferencias", "Preferencias", "Qué se sigue y cómo") {
            steps(
                "Incluir obras en pausa e Incluir Plan para leer.",
                "Mirar en otras fuentes vinculadas: para fechas cuando la activa no las da.",
                "Mostrar fechas estimadas.",
                "Consultar MangaUpdates.",
                "Avisar de capítulos nuevos.",
            )
            p("Un día previsto nunca avisa por sí solo: solo avisa un capítulo que de verdad ha salido.")
            go(SETTINGS_CALENDAR)
        }
        topic("nuevo", "Etiqueta Nuevo", "Hasta la medianoche") {
            p("Cuando se detectan capítulos nuevos, la obra lleva «NUEVO · N» hasta la medianoche de tu zona horaria, aunque la abras o la leas.")
            p("Se avisa una vez por obra y capítulo, venga de donde venga la detección. Si abres ese mismo capítulo antes del aviso, el aviso ya no sale.")
        }
        topic("diagnostico", "Diagnóstico de publicaciones", "Por qué una obra sale (o no) en un día") {
            p("En la ficha › Publicación › «Diagnóstico de publicaciones» se ve de dónde sale cada fecha, con qué precisión (día, hora con zona o sin zona confirmada), con qué confianza, las fuentes consultadas y las pendientes. El texto se puede copiar.")
        }
    }

    private fun backups() = category("copias", "Copias de seguridad", "Guardar y recuperar tus datos", TutorialIcon.BACKUP) {
        topic("manual", "Copia manual", "Crear una copia ahora") {
            steps(
                "Ajustes › Copias de seguridad.",
                "Pulsa «Hacer una copia ahora».",
                "Aparece en la lista con su tipo, fecha, tamaño, versión y formato.",
            )
            p("Las copias manuales nunca se borran solas.")
            go(SETTINGS_BACKUP)
        }
        topic("automaticas", "Copias automáticas", "Cada día, semana o mes") {
            p("Shiori hace copias automáticas cada día (de serie), cada semana, cada mes, o nunca. Elige una carpeta (por ejemplo Documentos/Shiori) para que sobrevivan a desinstalar la app.")
        }
        topic("retencion", "Retención", "Cuántas se conservan") {
            p("Se conservan las 3, 7 (de serie), 14 o 30 automáticas más recientes. Antes de borrar una antigua se comprueba la nueva. Los archivos que no son de Shiori nunca se tocan.")
        }
        topic("protegidas", "Copias protegidas", "Las previas a una actualización") {
            p("Antes de actualizar la base de datos, Shiori guarda una copia protegida. No se borra sola y no se restaura encima de tus datos: se usa con «Recuperar datos».")
        }
        topic(
            "restaurar", "Restaurar", "Volver a una copia",
            revision = 2,
            changes = "Las copias traen también tus reseñas; se explica qué se conserva al restaurar.",
        ) {
            steps(
                "Ajustes › Copias de seguridad.",
                "Elige la copia y pulsa «Restaurar».",
                "Al terminar verás, por tipo, cuántos registros había, cuántos eran nuevos, cuántos se actualizaron y cuántos ya estaban al día.",
            )
            p("Restaurar no borra nada del móvil: añade lo que falta y actualiza lo que en la copia es más reciente. Tus valoraciones y reseñas vuelven con sus fechas; si cambiaste una en el móvil después de hacer la copia, se queda la del móvil. Las copias de versiones anteriores (sin reseñas ni valoraciones) se restauran igual y no quitan las que tengas.")
            p("Si restauras una copia hecha antes de quitar una obra, la obra vuelve a la Biblioteca con lo que tenía en la copia.")
            p("Si una copia asocia una misma fuente a obras distintas, no se unen: se mantienen separadas y se informa. Las obras con descarga automática esperan tu confirmación en Descargas antes de descargar nada.")
        }
        topic("recuperar", "Recuperar datos", "Juntar lo que falta sin borrar") {
            steps(
                "Ajustes › Copias de seguridad.",
                "En una copia protegida (previa a una actualización), pulsa «Recuperar datos».",
                "Shiori la abre aparte y añade lo que falte en tus datos actuales: obras, progreso, historial.",
            )
            p("Lo que ya tienes no se borra ni se sustituye. Sirve, por ejemplo, si tras una actualización echas algo en falta.")
        }
        topic("dispositivo", "Cambiar de dispositivo", "Llevar todo a otro móvil") {
            steps(
                "En el móvil antiguo, Ajustes › Copias de seguridad › «Guardar copia en un archivo» (por ejemplo, en la nube o para pasarlo por cable).",
                "Instala Shiori en el nuevo y usa «Restaurar desde un archivo»: une la copia con lo que ya tengas.",
                "Vuelve a conectar MyAnimeList si lo usabas: la sesión no viaja en las copias.",
            )
            p("Las extensiones se vuelven a descargar de sus repositorios y se comprueba su firma.")
        }
        topic(
            "contenido", "Qué incluye y qué no", "Lo que va en una copia",
            revision = 2,
            changes = "Las copias incluyen tus reseñas y qué obras quitaste de Shiori o de MyAnimeList.",
        ) {
            p("Incluye: biblioteca, progreso, historial, estadísticas, vínculos de MyAnimeList (sin la sesión, y con qué obras quitaste de Shiori o de tu lista de allí), ajustes (también los del lector, generales y de cada obra), tus correcciones, repositorios, extensiones elegidas e idiomas, descargas automáticas y su modalidad, marcadores y notas, tus valoraciones (con los pesos de cada una y los generales), tus reseñas (con spoilers y fechas) y el progreso de estos tutoriales.")
            p("No incluye: la sesión de MyAnimeList ni ninguna contraseña, los archivos de las extensiones ni los capítulos descargados.")
        }
    }

    private fun customize() = category("personalizacion", "Personalización", "Colores, vista y consumo", TutorialIcon.CUSTOMIZE) {
        topic("tema", "Tema claro y oscuro", "Temas listos") {
            p("En Ajustes › Apariencia elige un tema: Shiori (oscuro con detalles rosas, el de serie), AMOLED, Océano, Bosque, Atardecer, Lavanda o Claro.")
            p("Todo Shiori, también estos tutoriales, usa el tema que elijas.")
            go(SETTINGS_APPEARANCE)
        }
        topic("colores", "Colores disponibles", "La rueda de color") {
            p("Con la rueda de color cambias el color principal, el secundario, el fondo, la etiqueta «NUEVO» y el color de cada estado de lectura. «Restablecer todos los colores» vuelve a los de Shiori.")
        }
        topic("cuadriculas", "Cuadrículas", "Biblioteca y Descargas") {
            p("La Biblioteca y Descargas tienen cada una su visualización: cuadrícula de 2, 3 o 4 columnas, o lista.")
            steps(
                "Biblioteca: botón de visualización de la propia Biblioteca, o Ajustes › Biblioteca › Visualización (3 columnas de serie).",
                "Descargas: su propio botón de visualización (lista de serie), independiente de la Biblioteca.",
            )
        }
        topic("lector", "Preferencias del lector", "Modo, leídos y datos") {
            p("En Ajustes › Lector: modo de lectura de serie, cuándo marcar capítulos como leídos, precarga y ahorro de datos (imágenes más ligeras). «Doble página, ajuste, orientación, brillo y pantalla completa» abre los ajustes del lector para todas las obras.")
            go(SETTINGS_READER)
        }
        topic("almacenamiento", "Almacenamiento", "Caché y descargas") {
            p("En Ajustes › Almacenamiento ves cuánto ocupa la caché de imágenes y puedes borrarla, y cuánto ocupan las descargas (tócalo para verlas o borrarlas). Lo de las descargas son solo los capítulos ya guardados: no cuenta la caché ni lo que se está bajando.")
            p("El tamaño máximo de la caché (de 150 MB a 1 GB) se elige en Ajustes › Lector › Caché temporal de imágenes. Borrar la caché no quita descargas ni progreso.")
            go(SETTINGS_STORAGE)
        }
        topic("red", "Red", "Wi-Fi, datos y ahorro") {
            steps(
                "Precargar solo con Wi-Fi (Ajustes › Lector).",
                "Descargas automáticas solo con Wi-Fi (Ajustes › Descargas automáticas).",
                "Ahorro de datos en el lector.",
            )
        }
    }

    private fun trouble() = category("problemas", "Solución de problemas", "Qué hacer cuando algo falla", TutorialIcon.TROUBLE) {
        topic("incompatibles", "Extensiones incompatibles", "Por qué una extensión no funciona") {
            p("Una extensión puede no encajar con la versión de Shiori o con la API de Mihon que implementa. Shiori lo detecta, la marca «Incompatible» y la desactiva sin desinstalarla ni cerrarse.")
            p("Busca una actualización de la extensión o usa otra fuente para esa obra.")
            go(EXTENSIONS)
        }
        topic("no-aparecen", "Obras que no aparecen", "Revisa estos puntos") {
            steps(
                "La obra puede no tener capítulos en español.",
                "Puede estar oculta por un filtro: +18, calidad de resultados o formato.",
                "Prueba la búsqueda ampliada o «Buscar en todas».",
                "Prueba con otro título (en inglés, japonés o coreano).",
                "Una fuente con error o sin respuesta no dice nada de si tiene la obra.",
            )
        }
        topic("capitulos", "Capítulos que no cargan", "En orden") {
            steps(
                "«Reintentar página».",
                "«Buscar alternativa» (y «Ampliar búsqueda»).",
                "Mira el estado de la extensión.",
                "Cambia de fuente desde la ficha si la actual no responde.",
            )
        }
        topic("diagnosticos", "Diagnósticos", "Dónde ver qué pasa") {
            steps(
                "Lector › Modo de lectura › «Calidad de esta página»: el progreso, la precarga y por qué un capítulo se marcó o no como leído.",
                "Ficha › Información técnica: diagnóstico de capítulos.",
                "Ficha › Publicación: diagnóstico de publicaciones.",
                "Extensiones: «Copiar informe» de cada extensión.",
            )
            p("Todos se pueden copiar y no incluyen datos de tu cuenta.")
        }
        topic("modo-seguro", "Modo seguro", "Si Shiori se cierra varias veces") {
            p("Si Shiori se cierra varias veces seguidas, arranca en modo seguro: sin ejecutar extensiones, con tu biblioteca, progreso, descargas y ajustes intactos.")
            steps(
                "Abre Extensiones.",
                "Reactiva las extensiones una a una para encontrar la que falla.",
                "«Salir del modo seguro» cuando esté resuelto.",
            )
        }
        topic("actualizaciones", "Actualizaciones", "Si no llega o no se instala") {
            steps(
                "Ajustes › Actualizaciones › «Buscar actualizaciones ahora».",
                "Si omitiste una versión, aquí puedes volver a buscarla.",
                "Si Android no instala, permite instalar aplicaciones desde Shiori cuando lo pida.",
            )
            go(SETTINGS_UPDATES)
        }
        topic("informar", "Cómo informar de un error", "Qué enviar") {
            steps(
                "Si Shiori se cerró, al abrirlo verás el motivo con un botón para copiarlo.",
                "Copia también el diagnóstico que corresponda (lector, capítulos, publicación o extensión).",
                "Abre una incidencia en la página del proyecto en GitHub (sección Issues) con lo copiado y qué estabas haciendo.",
            )
            warn("No incluyas contraseñas, tokens ni datos de tu cuenta. Los diagnósticos de Shiori ya los excluyen.")
        }
    }
}
