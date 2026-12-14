# Asuna Music

La pestaña Música busca por título, artista y álbum dentro del catálogo incluido y los archivos que el usuario selecciona con **＋ Audio**. Solo se guardan las referencias a esos archivos, sus metadatos y miniaturas. Los favoritos y las listas se guardan por cuenta en el teléfono. Las listas siguen el orden de la biblioteca.

Toca una pista para reproducir los resultados actuales. La portada del minirreproductor abre la barra de posición. El corazón cambia los favoritos y **⋯** permite editar la pertenencia a listas. Las llamadas de AsunaChat pausan la música y la reanudación es manual. Android administra el foco de audio para otras interrupciones.

## Componentes y fuentes

- [AndroidX Media3](https://github.com/androidx/media) 1.4.1, ExoPlayer y Session, licencia [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0). Misma versión que Transformer en la app. MediaSessionService mantiene la reproducción y la notificación multimedia.
- [AndroidX Core KTX](https://github.com/androidx/androidx/tree/androidx-main/core) 1.13.1, Apache 2.0. La interfaz usa las vistas nativas y los estilos de AsunaChat.
- [JUnit 4](https://github.com/junit-team/junit4) 4.13.2, EPL 1.0, solo para pruebas.
- Life of Riley, Local Forecast, Monkeys Spinning Monkeys, Sneaky Snitch y Wallpaper, de Kevin MacLeod ([Incompetech](https://incompetech.com/music/royalty-free/licenses/)), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Grabaciones sin cambios. Las portadas de sustitución se dibujan en el teléfono.

Las pistas remotas se solicitan directamente a Incompetech por HTTPS. El catálogo es limitado y depende de la disponibilidad del proveedor. Las búsquedas no generan solicitudes de red. No se añadieron rutas al servidor ni se modificó la música de estados y notas.

## Verificación previa a publicar

Con JDK 17 o 21, Gradle 8.7 y Android SDK 34, ejecutar `gradle testDebugUnitTest assembleDebug`. No ejecutar el flujo de publicación para probar.

En un teléfono Android ARM, comprobar lo siguiente antes de distribuir.

1. Importar dos audios con y sin portada, buscar por álbum y volver a abrir la app para comprobar permisos, favoritos y listas.
2. Reproducir, abrir un chat, bloquear la pantalla y probar los controles de la notificación y la desconexión de auriculares.
3. Recibir, rechazar y realizar llamadas de voz y vídeo. Comprobar que el audio permanece en pausa hasta reanudarlo.
4. Probar modo avión, archivo eliminado, estados, grupos, notas de voz y creación de chats con el botón central.
