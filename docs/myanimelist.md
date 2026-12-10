# MyAnimeList en Shiori — cómo funciona la sincronización

Etapa C.0 §3. Describe el comportamiento de la versión en desarrollo de la etapa C (código en
`app/src/main/java/com/mangamanhwa/app/data/mal/`). Nada de lo que hace Shiori borra entradas de tu
lista de MyAnimeList.

## Vincular no es añadir

- **Vincular** una obra de Shiori es saber cuál es su entrada de MyAnimeList (su número). Queda en
  la tabla `mal_links` y no cambia nada en tu lista.
- **Añadir** es crear esa entrada en tu lista de MyAnimeList (con un estado). Solo ocurre si la
  preferencia «Añadir obras nuevas a tu lista» está encendida, o si vinculas o confirmas la obra a mano.
- En la ficha, una obra vinculada que aún no consta en tu lista lo indica: «vinculada (no consta aún
  en tu lista)».

## Qué es automático y qué necesita «Sincronizar ahora»

| Qué | Cuándo | Automático |
| --- | --- | --- |
| Enviar un cambio de Shiori (estado, capítulo leído) | Unos 4 s después del cambio; los cambios seguidos se agrupan en un envío | Sí, si hay cuenta conectada |
| Reenviar lo que falló (p. ej. leyendo sin internet) | En cuanto vuelve la conexión, aunque la app esté cerrada (WorkManager, con red) | Sí, con «Enviar lo pendiente al volver la conexión» |
| Traer los cambios hechos en MyAnimeList | Al sincronizar: 20 s después de abrir la app si hace más de 6 h de la última, y en la revisión de capítulos nuevos de segundo plano (cada 6 h, si hace más de 5 h) | Sí, con «Sincronizar sola» |
| Sincronizar toda la biblioteca en los dos sentidos | Al pulsar «Sincronizar ahora» | Manual |
| Importar toda tu lista a la biblioteca | Al pulsar «Importar mi lista de MyAnimeList» | Manual |
| Marcar en Shiori los capítulos leídos en MyAnimeList | Al abrir la ficha de la obra (solo en su fuente activa) | Sí, con «Traer cambios de MyAnimeList» |

Android decide el momento exacto de los trabajos en segundo plano (ahorro de batería): no hay
servicios permanentes ni consultas continuas.

## Al añadir una obra a Shiori

1. Se busca su entrada de MyAnimeList, de la más segura a la menos segura:
   el número que ya tiene la obra (identidad), el que da MangaDex, el que se supo por MangaDex de una
   obra de extensión, el de MangaDex encontrado por título, y por último una búsqueda por título en
   MyAnimeList.
2. La búsqueda por título es **segura** solo si exactamente una obra (sin contar novelas) tiene ese
   título y su tipo (manga, manhwa, manhua) no contradice el país de origen conocido. Entonces se vincula.
3. Si hay **varias** obras con el mismo título, o el tipo no cuadra, es **dudosa**: no se vincula ni se
   envía nada; en la ficha aparece «¿Es "X" en MyAnimeList?» con «Sí, vincular», «No es esta» y
   «Elegir otra». En Ajustes > MyAnimeList > Pendiente se listan las obras que esperan confirmación.
   Si respondes «No es esta», no se vuelve a proponer esa misma entrada.
4. Si no se encuentra, se vuelve a probar al cabo de una semana. Siempre se puede vincular a mano.
5. Añadir a la biblioteca de Shiori nunca espera a MyAnimeList ni se bloquea por él.

MyAnimeList no acepta búsquedas de menos de 3 caracteres: los títulos muy cortos (p. ej. «86») se
vinculan por MangaDex o a mano (por número o enlace).

## Leyendo sin conexión

- El progreso se guarda en Shiori como siempre.
- El envío falla, la obra queda **pendiente** (`dirty` en `mal_links`) y se programa un único trabajo
  que la envía al volver la conexión (con reintentos espaciados; si siguen fallando, se envía en la
  próxima sincronización).
- Ajustes > MyAnimeList > Pendiente muestra cuántas obras tienen cambios sin enviar y los últimos
  errores («sin conexión», «MyAnimeList no respondió a tiempo», o el mensaje del servidor).

## Cola persistente

La cola es la propia base de datos: cada vínculo con cambios sin enviar está marcado. Sobrevive a
cerrar la app o reiniciar el móvil. Los envíos son **idempotentes**: solo se manda lo que cambió desde
la última vez (repetir un envío no hace nada), y los capítulos leídos se envían como «hasta el
capítulo N», nunca como «+1».

## Errores

- Un fallo con una obra no detiene las demás.
- Sin internet o con MyAnimeList caído: la obra queda pendiente (ver arriba).
- Sesión caducada: se renueva sola; si no se puede, hay que volver a conectar la cuenta.
- Ningún error borra datos de Shiori ni de MyAnimeList.

## Conflictos

- **Estado**: se compara con el estado en el que coincidían la última vez. Si solo cambió un lado,
  manda ese. Si cambiaron los dos, gana el cambio más reciente, salvo que el de Shiori esté pendiente
  de envío (entonces gana Shiori).
- **Capítulos leídos**: siempre el mayor de los dos. Nunca se reducen en MyAnimeList (releer o
  desmarcar en Shiori no baja el número allí).
- Un capítulo desmarcado a mano en Shiori no se vuelve a marcar solo hasta que en MyAnimeList se
  avance más.
- **Valoración**: Shiori no tiene nota propia; solo muestra la tuya de MyAnimeList y nunca la cambia.

## Cuentas

- Cada vínculo guarda la cuenta a la que pertenece. Con otra cuenta conectada, los vínculos y los
  cambios pendientes de la anterior **no se envían ni se mezclan**; aparecen en «Revisar vínculos» y
  solo pasan a la nueva cuenta si lo pides expresamente.
- Desconectar no cambia tu biblioteca ni tu lista de MyAnimeList; se olvida en qué estado coincidían
  para volver a comparar al reconectar.
- Las llaves de sesión se guardan cifradas en el móvil y no van en las copias de seguridad.

## Preferencias (Ajustes > MyAnimeList)

| Preferencia | Predeterminado | Efecto |
| --- | --- | --- |
| Sincronizar sola | Sí | Sincronización completa periódica (ver tabla de arriba) |
| Capítulos leídos | Sí | Enviar los capítulos leídos |
| Estados de lectura | Sí | Enviar y recibir el estado. Al añadir una obra a tu lista se envía su estado siempre, porque es lo que crea la entrada |
| Valoraciones | Sí | Traer tu nota de MyAnimeList para verla en la ficha |
| Añadir obras nuevas a tu lista | Sí | Añadir a tu lista las obras vinculadas con seguridad que aún no están. Apagado: se vinculan, pero solo se añaden si las vinculas o confirmas a mano |
| Enviar lo pendiente al volver la conexión | Sí | Programar el envío de lo pendiente con red |
| Traer cambios de MyAnimeList | Sí | Aplicar en Shiori el estado y los capítulos leídos cambiados allí. Apagado: Shiori manda (sin reducir nunca los capítulos de MyAnimeList) |

Estas preferencias van en las copias de seguridad (las llaves de sesión no).

## Metadatos de MyAnimeList (desde la v1.0.80)

MyAnimeList es la referencia de los datos de una obra cuando se conoce su número:

- Se piden tipo (`media_type`), títulos alternativos, autores, géneros, `nsfw`, número de capítulos y
  estado. Con la cuenta conectada se usa la sesión; sin ella, el Client ID de la compilación (cabecera
  `X-MAL-CLIENT-ID`). Un fallo sin cuenta no cierra ninguna sesión.
- Se guardan 30 días en la tabla `mal_meta` (no va en las copias: se vuelve a pedir). Como mucho dos
  peticiones a la vez, una sola aunque la pidan varias tarjetas, y 10 minutos de pausa si falla.
- El tipo da el formato: manga, one-shot y doujinshi → Manga; manhwa → Manhwa; manhua → Manhua;
  novel, light_novel y oel → incompatible.
- +18 solo por lo sexual: géneros Hentai o Erotica, o `nsfw` «black». «gray», seinen, gore o violencia
  no lo hacen +18. Manda sobre MangaDex y sobre las etiquetas genéricas de las fuentes; las etiquetas
  explícitas de la propia fuente siguen contando.
- En la ficha: «Datos de MyAnimeList (consultados el …)» en la información técnica.
- El número de MyAnimeList que muestra una extensión al buscar su título no se toma como suyo: solo
  cuenta el de MangaDex (que sí lo da) o el que vincula el usuario.
