# Hoja de ruta de Shiori

Estado de la auditoría y de cada corrección: `docs/auditoria-v1.0.37.md`. Aquí, lo aprobado para
fases posteriores. **Nada de esto se implementa hasta que lo autorice el usuario**, después de la
segunda auditoría externa.

## Siguiente paso

1. Segunda auditoría externa sobre la v1.0.51 (paquete con APK, código, pruebas y documentación),
   comparándola con la v1.0.37.
2. Cerrar C1 (capítulos de «I Killed the Main Player») con el diagnóstico del móvil.

## Aprobado para fases posteriores

### Fichas y capítulos

- **Ordenar capítulos** de forma ascendente o descendente (orden guardado por obra).
- **Localizar el capítulo actual**: desplaza la lista y resalta el capítulo donde se dejó la lectura,
  sin abrir el lector («Continuar leyendo» se queda).
- **Aclaración del usuario**: estos dos botones van en **todas las fichas de obras**, no solo en las
  descargadas, y funcionan igual se llegue desde Biblioteca, Descargas, Explorar, Historial o
  cualquier otra pantalla.

### Descargas

- Pulsar una obra en Descargas abre directamente su ficha (también sin internet).
- Filtro para ver solo los capítulos descargados.
- Mantener número y tamaño; borrar por capítulo o por obra.

### Biblioteca y vistas

- Cuadrículas de 2, 3 o 4 columnas y vista de lista (3 columnas por defecto).
- Personalización independiente por pantalla (Biblioteca, Explorar, Descubrir), en Ajustes →
  Apariencia y con un botón rápido; se guarda y va en las copias.
- Etiqueta «Nuevo» hasta las 00:00 (hora local) del día siguiente; no desaparece al abrir, leer ni
  reiniciar; es distinta del número de capítulos pendientes.
- Corregir a mano el formato de una obra (manga, manhwa, manhua).
- Quitar una obra de forma independiente: solo de Shiori, solo de MyAnimeList o de las dos (nunca
  borrado remoto automático).

### Calendario y avisos

- Calendario inteligente: obras sin día de publicación conocido, pausas, temporadas, obra terminada
  o cancelada.
- Avisos avanzados: nuevas temporadas, regreso de hiatus, traducciones nuevas, fuente encontrada para
  obras sin fuente; tipos y frecuencia configurables, horas de silencio, historial de avisos y enlace
  directo. Nunca inventar eventos.

### Fuentes

- Optimizar el sistema de fuentes; carga lenta de algunos capítulos (falta reproducirla).
- Ajustes propios de cada extensión y resolver el bloqueo de Cloudflare desde la app.
- Mieruko-chan: posible sentido de lectura incorrecto (sin investigar).

### Documento maestro

- Mejoras estéticas y funciones del documento maestro: no se empiezan hasta cerrar la auditoría.

### GitHub

- Revisar qué versiones se quedan; durante el desarrollo no se borra ninguna.
