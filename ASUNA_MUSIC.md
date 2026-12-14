# Asuna Music

La pestaña Música busca por título, artista y álbum dentro del catálogo incluido y los archivos que el usuario selecciona con **＋ Audio**. Solo se guardan las referencias a esos archivos, sus metadatos y miniaturas. Los favoritos y las listas se guardan por cuenta en el teléfono. Las listas siguen el orden de la biblioteca.

Toca una pista para reproducir los resultados actuales. La portada del minirreproductor abre la barra de posición. El corazón cambia los favoritos y **⋯** permite editar la pertenencia a listas. Las llamadas de AsunaChat pausan la música y la reanudación es manual. Android administra el foco de audio para otras interrupciones.

## Componentes y fuentes

- [AndroidX Media3](https://github.com/androidx/media) 1.4.1, ExoPlayer y Session, licencia [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0). Misma versión que Transformer en la app. MediaSessionService mantiene la reproducción y la notificación multimedia.
- [AndroidX Core KTX](https://github.com/androidx/androidx/tree/androidx-main/core) 1.13.1, Apache 2.0. La interfaz usa las vistas nativas y los estilos de AsunaChat.
- [JUnit 4](https://github.com/junit-team/junit4) 4.13.2, EPL 1.0, solo para pruebas.
- [Incompetech](https://incompetech.com/music/royalty-free/pieces.json), 1.443 obras de Kevin MacLeod, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). El índice incluido conserva el nombre de archivo y título. Las grabaciones se reproducen sin cambios desde el proveedor.
- [Audius](https://docs.audius.org/), tendencias y búsqueda de pistas públicas disponibles para streaming. Se excluyen las restringidas. Las portadas de sustitución se dibujan en el teléfono.
- [Radio Browser](https://api.radio-browser.info/), búsqueda de emisoras por nombre. Solo flujos HTTPS MP3 y AAC sin HLS. La disponibilidad depende de cada emisora.
- [Apple iTunes Search](https://developer.apple.com/library/archive/documentation/AudioVideo/Conceptual/iTuneSearchAPI/), resultados con enlaces al servicio oficial. La reproducción externa puede requerir cuenta o suscripción.
- JSON-java 20240303, solo para pruebas JVM.

**Explorar** muestra tendencias de Audius cuando el campo está vacío. Al pulsar Buscar, el panel de Música carga los resultados oficiales de YouTube o YouTube Music. Al seleccionar un vídeo compatible aparece el reproductor oficial en esa misma pestaña. También puedes pegar un enlace de vídeo en el buscador. Pulsa el botón de reproducción del vídeo para empezar.

La búsqueda requiere Android System WebView y conexión a Internet. Se pausa el reproductor nativo al entrar en el panel. YouTube se cierra al salir de Música o al pasar la app a segundo plano. El audio de YouTube no se incorpora al minirreproductor ni se extrae del vídeo. El proveedor puede restringir la reproducción integrada. El panel no abre aplicaciones externas automáticamente.

Desliza la fila de filtros para elegir un proveedor. **Más** amplía los resultados de Audius y radio. La cola contiene hasta 50 pistas alrededor de la seleccionada para limitar el uso de memoria.

Al buscar en Audius, Radio o Apple Music, la consulta se envía directamente al proveedor correspondiente tras una breve pausa. Los botones ↗ abren búsquedas externas en el servicio elegido. Mi música, Incompetech, favoritos y listas filtran localmente. No se añadieron rutas al servidor ni se modificó la música de estados y notas.

## Verificación previa a publicar

Con JDK 17 o 21, Gradle 8.7 y Android SDK 34, ejecutar `gradle testDebugUnitTest assembleDebug`. No ejecutar el flujo de publicación para probar.

En un teléfono Android ARM, comprobar lo siguiente antes de distribuir.

1. Importar dos audios con y sin portada, buscar por álbum y volver a abrir la app para comprobar permisos, favoritos y listas.
2. Reproducir, abrir un chat, bloquear la pantalla y probar los controles de la notificación y la desconexión de auriculares.
3. Recibir, rechazar y realizar llamadas de voz y vídeo. Comprobar que el audio permanece en pausa hasta reanudarlo.
4. Probar modo avión, archivo eliminado, estados, grupos, notas de voz y creación de chats con el botón central.
