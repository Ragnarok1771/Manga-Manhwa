# Capítulos y comparación de fuentes (etapa C.2)

Este documento explica cómo Shiori decide qué entradas de una fuente son capítulos de la historia y
cómo compara las fuentes de una obra. El código está en `data/works/ChapterClassifier.kt` y
`data/works/ProviderCoverage.kt`.

## 1. Clasificación de cada entrada

Solo se usa lo que la fuente dice de cada entrada: número, título, idioma y grupo. No se descargan
imágenes.

| Clase | Cuenta para la historia | Regla |
|---|---|---|
| Capítulo de novela (texto) | No | El título lo marca como novela: «[Novela]», «(Light Novel)», «Novela: …», «Web novel 12»… (se mira antes que las demás reglas). Una fuente con solo capítulos de texto es incompatible; con mezcla, queda pendiente de confirmar |
| Capítulo | Sí | Número entero |
| Capítulo intermedio | Sí | Número decimal (10.5). No se descarta. |
| Parte de un capítulo | Sí, una vez por número | Título con "Parte 2", "part 1" o "(1/2)" |
| Historia paralela | No (se cuenta como extra) | "Side story", "historia paralela", "omake", "gaiden"; o "extra"/"bonus" al principio o al final |
| Especial | No (se cuenta como extra) | "Especial"/"special" al principio o al final del título |
| Aviso | No | El título empieza por "aviso", "notice", "hiatus", "comunicado", "nota del scan"…; o es solo "pausa", "break", "información"… |
| Anuncio | No | El título empieza por "anuncio" o "announcement"; o es solo "novedades" o "news" |
| Resumen o reseña | No | El título empieza por "recap"; o es solo "resumen", "reseña" o "review" |
| Publicidad | No | El título empieza por "publicidad", "patreon", "discord", "reclutamiento"…; o es solo "promo" |
| Repetido | No | Mismo número, idioma, grupo, título y clase que otra entrada |
| Sin clasificar | No (se avisa de la duda) | Sin número ni palabras reconocibles |

Hay palabras que también pueden ser el título de un capítulo de verdad, como "Break", "Información"
o "Resumen". Esas solo cuentan como aviso si son el título entero. Un capítulo que solo menciona la
palabra más adelante ("El aviso del rey") sigue siendo un capítulo.

Las traducciones del mismo número en otro idioma o de otro grupo no son repetidos, pero tampoco
cuentan dos veces.

Los avisos y las demás entradas excluidas se siguen viendo en la lista y se pueden abrir. Llevan una
etiqueta ("Aviso (no cuenta)") y las dudosas dicen "(dudoso)".

## 2. Dónde se aplica

- **Último capítulo y capítulos nuevos** (revisión de la biblioteca y notificaciones): solo cuentan
  los capítulos de la historia. Un aviso con número no avisa como capítulo nuevo.
- **Progreso**: abrir y terminar un aviso guarda la posición. No cuenta como capítulo leído, ni en
  "hasta dónde vas", ni en MyAnimeList, ni en las estadísticas. "Continuar" salta los avisos.
- **Historial**: lo guardado antes no se cambia. Esto no es retroactivo.
- **Recuento de Explorar** (capítulos de las obras de extensiones): capítulos de la historia más las
  entradas sin clasificar. Así un oneshot sin número no se da por vacío.
- **Comparación de fuentes y búsqueda de fuente para MyAnimeList**: ver los puntos 3 y 4.

## 3. Lo que tiene cada fuente (cobertura)

Para cada fuente se calcula:

- los capítulos distintos de la historia;
- el último capítulo;
- dónde empieza;
- los huecos (capítulos enteros que faltan entre el primero y el último);
- los extras, los avisos excluidos, los repetidos y los sin clasificar;
- los idiomas;
- si tiene el capítulo que le toca al usuario.

Desde las correcciones de cierre de la etapa C (`docs/auditoria-v1.0.62.md` §7):

- Las partes decimales de un capítulo que no existe entero (140.1 y 140.2 sin 140) cuentan como **un**
  capítulo; si falta alguna parte, se avisa como «capítulo partido incompleto».
- Si la numeración vuelve a empezar en cada tomo, se cuenta por tomo y se dice «numeración por volumen».
- Los capítulos en idiomas que no se pueden leer (no español) no cuentan; se dice cuántos hay.
- Cada capítulo tiene «Corregir clasificación…» en su menú: la corrección del usuario manda sobre las
  reglas (se guarda en el móvil, no en las copias).

Cada comprobación tiene un estado: comprobando, comprobada (con su cantidad), cero confirmado, error
o tiempo agotado. Si no se sabe, el estado es desconocido. Nunca se enseña "0" si una fuente está
pendiente o falló.

Lo comprobado se guarda en la tabla `provider_coverage` (migración 13→14, que solo añade la tabla) y
se muestra con su fecha:

- Mientras sea reciente (6 horas) no se vuelve a preguntar a la fuente.
- Los errores y los tiempos agotados se vuelven a intentar.
- "Actualizar" fuerza una comprobación nueva.
- Se comprueban como mucho 3 fuentes a la vez, con 20 s por fuente.
- Sin conexión no se cuentan los capítulos descargados como si fueran los de la fuente.

## 4. Recomendación de fuente

Se ordena por estas reglas, en este orden:

0. Es la misma obra en un formato compatible: las novelas, los formatos incompatibles y las fuentes de
   otra obra (por MyAnimeList) nunca se recomiendan; las dudosas tampoco hasta confirmarse. Desde la
   v1.0.80 cada fuente se juzga **por sus propios datos** (su título, sus etiquetas, su país en
   MangaDex, su número de MyAnimeList y el tipo de esa entrada, sus capítulos de texto) o por lo que
   diga el usuario («Sí es esta obra» / «No es» / «Deshacer»); estar vinculada o el formato de la obra
   no bastan. Una fuente con muchos más capítulos que la que se lee (más de un 25 % + 5) queda
   pendiente: puede ser la novela.
1. Tiene **completo** el capítulo que le toca al usuario (antes que tener solo una parte de él), y
   luego menos capítulos partidos incompletos.
2. Es la misma edición. Una edición a color, remasterizada o una novela no se compara de igual a
   igual.
3. Tiene más capítulos distintos de la historia. Entre 102 y 100 equivalentes, gana la de 102.
4. Su último capítulo de la historia es más alto.
5. Tiene menos huecos.
6. Es más estable (no está suspendida) y más rápida en la comprobación.
7. Tiene más extras.
8. Si todo empata, se queda la fuente activa.

Ni el número total de entradas ni el número de capítulo más alto deciden solos.

Si falta alguna fuente por comprobar o alguna falló, la mejor se marca como **"Mejor comprobada"** y
se dice que la comparación está incompleta. Solo se marca **"Recomendada"** cuando todas se han
comprobado. Una fuente elegida a mano nunca se cambia sola: la recomendación solo se muestra.

## 5. Dónde se ve

- **Buscar en otras fuentes / Buscar dónde leerla**: cada candidata muestra lo que tiene antes de
  elegirla. Se ven primero las del mismo título y, dentro de ellas, las que más cubren.
  - Las del mismo título se comprueban siempre, y de las demás solo las 6 primeras. En total se
    comprueban hasta 16 solas; el resto tiene un botón "Comprobar".
  - Arriba se muestra lo que tiene la fuente actual, para comparar.
  - Nada se vincula solo.
- **Fuentes de esta obra** (al final de la ficha): todas las fuentes vinculadas, con la activa, la
  recomendada y lo que tiene cada una. Se puede cambiar de fuente sin volver a buscar, y al cambiar
  se conservan el estado, los capítulos leídos, la valoración, el historial, las descargas y los
  vínculos. La página a medias no pasa a otra fuente, porque la paginación puede ser distinta. Si la
  extensión de una fuente no está instalada, se muestra lo último que se supo de ella.
- **MyAnimeList** (búsqueda automática de dónde leer): elige entre las candidatas con las mismas
  reglas, en vez de por el número de capítulo más alto.
