# M2: rendimiento antes y después (§24)

**Nivel: simulado.** Todo lo de este documento se midió en el ordenador (JVM + Robolectric) con una fuente
simulada, sin ninguna petición real y sin descargar contenido de proveedores reales. Sirve para comparar
v1.0.120 (antes de M2) con M2 en las mismas condiciones. No dice cuánto tarda nada en el teléfono, y no se
promete ninguna velocidad. En el teléfono, el lector tiene su propio *Diagnóstico* (fluidez, memoria,
precarga), que es lo que hay que mirar allí.

## 1. Lector vertical real (`ReaderM2Benchmark`)

**Qué se mide.** La pantalla real del lector (`ReaderScreen` + `ReaderViewModel`) con una obra simulada de
3 capítulos de 16 páginas de 720×2000 px, cada una de un color distinto. Así se sabe qué página se ve en el
centro de la pantalla y si está en negro. La fuente tarda 150 ms en dar los datos y 60 ms por imagen. La
pantalla es de 360×640 dp. El mismo archivo de prueba se compila con v1.0.120 y con M2 (solo usa lo que
existe en las dos).

**El recorrido.**

1. Abrir el capítulo 1 y esperar a ver su primera página.
2. Leerlo deslizando hasta el final, como una persona. Tras cada deslizamiento se mira si el centro de la
   pantalla está en negro (sin página).
3. Antes de pasar al capítulo 2, contar cuántas de sus imágenes ya pidió la precarga.
4. Abrir el capítulo 2 y esperar a ver su primera página.
5. Leer un poco del 2, salir del lector (como al cerrarlo) y volver a abrirlo: tiempo hasta ver la página
   en la que se dejó.
6. Al final: peticiones de imágenes (y cuántas repetidas), imágenes decodificadas y memoria usada.

**Preparación.**

- La precarga está en «solo Wi-Fi» de serie y la red simulada no es Wi-Fi. En la prueba se desactiva «solo
  Wi-Fi» (ver §1.3).
- En Robolectric el reloj de Android no avanza solo, y la precarga espera 1,5 s antes de empezar. La prueba
  adelanta ese reloj lo mismo que pasa el tiempo real. Sin eso, la precarga nunca empezaba, en ninguna de
  las dos versiones.

**Cómo se midió.** 7 rondas de cada versión, alternadas (M2, v1.0.120, M2…), para que la variación de la
máquina afecte igual a las dos. Abajo va la mediana y, entre paréntesis, el mínimo y el máximo.

### 1.1 Resultado

| Medida | v1.0.120 | M2 | Diferencia |
|---|---|---|---|
| Abrir el capítulo hasta ver la primera página | 1947 ms (1827–2053) | 2027 ms (1736–2073) | +4 %, dentro del ruido |
| Leer el capítulo 1 (11 deslizamientos) | 1481 ms (1282–1554) | 1476 ms (1352–1575) | igual |
| Imágenes del capítulo 2 ya pedidas por la precarga | 5 de 16 (3–6) | 5 de 16 (5–6) | igual |
| Pasar al capítulo 2 (precargado) | 142 ms (109–189) | 149 ms (91–162) | +7 ms, dentro del ruido |
| Volver a abrir el capítulo 2 en la página guardada | 446 ms (402–464) | 446 ms (412–478) | igual |
| Página guardada al volver | la 9, la misma que se dejó (7 de 7) | la 9, la misma que se dejó (7 de 7) | igual |
| Peticiones de imágenes | 34 | 34 (35 en una ronda) | igual |
| Imágenes pedidas dos veces | 3 | 3 (4 en una ronda) | igual |
| Imágenes decodificadas | 62 | 62 | igual |
| Memoria usada al final | 92–94 MB | 93–94 MB | igual |
| Página en negro justo después de deslizar | 0 de 77 deslizamientos | 1 de 77 | ver §1.2 |

### 1.2 Lo que se encontró

**Un retraso que añadía M2 al abrir un capítulo (corregido).** En una primera tanda, pasar al capítulo
precargado tardaba 166 ms en M2 frente a 125 ms antes. Sin precarga no había diferencia (~500 ms las dos
versiones), porque la espera de la red lo tapaba. La causa: al abrir cada capítulo, M2 esperaba a consultar
en la base de datos la obra de sus marcadores y notas antes de mostrar las páginas. Ahora esa consulta va
justo después de mostrarlas. Un marcador puesto en ese instante no se pierde: si hace falta, la obra se
consulta en ese momento. Con el cambio, las 7 rondas alternadas de §1.1 quedan iguales que antes.

**Página en negro tras deslizar.** En todas las rondas con precarga apareció 3 veces: 1 en v1.0.120 (de 15
rondas) y 2 en M2 (de 19 rondas). Las tres veces la página apareció enseguida, mientras la prueba esperaba.
Es la imagen que aún estaba llegando de la fuente simulada (60 ms), no una página que se queda en negro.
Pasa en las dos versiones. **No demuestra que las páginas negras estén resueltas en el teléfono**: esa
regresión sigue abierta.

**Imágenes pedidas dos veces.** Son las mismas en las dos versiones: la primera página del capítulo 1, y
las páginas 14 y 15 del capítulo 2. Estas dos se estaban pidiendo al cerrar el lector, se cancelaron y se
volvieron a pedir al reabrirlo. M2 no lo cambia. No se ha tocado, porque es un comportamiento anterior y
aprobado.

### 1.3 Sin precarga (con «solo Wi-Fi» y red que no es Wi-Fi)

Tanda anterior al cambio de §1.2 y a adelantar el reloj de Android: la precarga no actuaba en ninguna de
las dos versiones. 11 rondas de cada una, alternadas.

| Medida | v1.0.120 | M2 (antes del cambio de §1.2) |
|---|---|---|
| Pasar al capítulo 2 | 465 ms (451–515) | 492 ms (459–523) |
| Imágenes del 2 pedidas antes de abrirlo | 0 de 16 | 0 de 16 |
| Volver a la página guardada | 439 ms (421–469) | 463 ms (440–493) |
| Página guardada al volver | la misma (11 de 11) | la misma (11 de 11) |
| Página en negro tras deslizar | 0 en 11 rondas | 1 en 2 de las 11 rondas (apareció enseguida) |

Aquí M2 salía unos 25 ms más lento al abrir un capítulo y al volver a él. Es el retraso de §1.2: se
corrigió, y en §1.1 (con el cambio) ya no aparece.

## 2. Descargas (`DownloadBenchmark`)

**Qué se mide.** La misma medición de M1.2 con un proveedor simulado: 12 páginas por capítulo, una espera
por imagen y un enlace compartido de ancho limitado. Se hicieron 3 rondas de cada versión, alternadas. Lo
que cambia M2 en las descargas: cada imagen se comprueba por su contenido (sin decodificarla), un capítulo
solo se completa con todas sus imágenes válidas, y lo ya bajado de un intento fallido se guarda aparte.

En M2, las imágenes simuladas son imágenes JPEG válidas, porque la comprobación rechaza bytes que no lo
son. En v1.0.120 eran bytes con cabecera JPEG. El tamaño es el mismo.

| Medición | v1.0.120 (cap./min) | M2 (cap./min) |
|---|---|---|
| Manual · 10 capítulos | 95,2–96,4 | 95,8–97,0 |
| Manual · 30 capítulos | 98,7–98,8 | 99,3–99,6 |
| Automática · 3 obras × 10 | 98,3–99,0 | 98,6–100,0 |
| Con el lector abierto (1 imagen a la vez) | 49,9–50,2 | 50,1–50,2 |
| Lector abierto y precarga | 47,9–48,4 | 47,9–48,3 |
| 1 fallo cada 25 peticiones | 58,6–58,8 | 58,8–59,4 |
| 2 capítulos ya precargados por el lector | 112,8–114,1 | 115,3–115,9 |

- **Velocidad:** la misma. La comprobación de las imágenes no se nota.
- **Peticiones, reintentos e imágenes a la vez:** iguales (3 a la vez, 1 con el lector abierto).
- **Base de datos:** las mismas consultas, escrituras y comprobaciones de espacio.
- **Página visible del lector mientras se descarga:** 91–95 ms en las dos versiones.
- **Memoria.** Tras terminar y liberar la basura, queda **0 MB** ocupados en las dos versiones: nada se
  retiene. El pico durante la descarga sí es algo mayor en M2. En 30 capítulos son 27–31 MB, frente a
  20–22 MB en v1.0.120. Es memoria temporal que el recolector aún no ha liberado, no memoria que la app
  guarde. No se ha encontrado de dónde sale: las cuentas de peticiones y de base de datos son idénticas, y la
  comprobación de cada imagen solo lee su cabecera y su final, sin copiarla. Puede deberse en parte a las
  imágenes de prueba distintas. Se deja anotado como dato y no como problema resuelto; en el teléfono no se
  ha medido.

## 3. Lo que no se ha medido

- **Fotogramas y recomposiciones** en el teléfono: Robolectric no dibuja como el teléfono. Las pruebas de
  fluidez (`ReaderSmoothnessTest`) comprueban que el lector no se repinta en cada fotograma, pero no miden
  fotogramas reales. El *Diagnóstico* del lector sí los mide en el teléfono.
- **Sesiones largas reales** (50 capítulos) y **memoria en el teléfono**: pendientes en la lista de
  comprobación ([m2-checklist-telefono.md](m2-checklist-telefono.md)).
- **El zoom vertical** no cambia lo que se carga ni lo que se decodifica (amplía lo ya dibujado): no se ha
  medido aparte.

## 4. Cómo repetirlo

```
./gradlew :app:testDebugUnitTest --tests '*ReaderM2Benchmark' -Dperf=/ruta/resultados.md
./gradlew :app:testDebugUnitTest --tests '*DownloadBenchmark' -Dperf=/ruta/descargas.md
```

Cada ejecución añade una fila al archivo indicado. Para comparar con v1.0.120, se copia el mismo
`ReaderM2Benchmark.kt` a una copia de trabajo de esa versión y se alternan las ejecuciones.
