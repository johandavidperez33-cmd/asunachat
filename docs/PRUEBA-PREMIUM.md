# AsunaChat 1.296-prueba

Rama `mejoras-premium-10` sobre `2526d19`. Compilación de depuración para pruebas en Android 8 o posterior, ARM de 32 y 64 bits. No se publicó ni se cambió el servidor oficial.

**Usar primero un teléfono de prueba.** La APK comparte paquete y firma con 1.295. Android puede actualizar la instalación existente y no suele permitir volver a una versión inferior conservando los datos. La siguiente versión oficial deberá superar el código 296 para que el actualizador de esta APK la detecte.

## Cómo probar sin tocar producción

1. En una máquina aislada con Node 22.24 y una carpeta de datos de prueba, descomprimir el paquete del servidor y ejecutar `node servidor/servidor.js`. Mantener juntos `servidor.js` y `espacios.js`. El puerto predeterminado es 8200. Comprobar `GET /api/salud` y usar un acceso HTTPS de pruebas.
2. En una instalación nueva, mantener pulsado el logotipo en la pantalla de acceso y escribir la dirección HTTPS del servidor de pruebas. Usar cuentas de prueba. El modo interno «local» y el servidor anterior no implementan las rutas nuevas. No cerrar sesión en una cuenta real para probar.
3. Crear una comunidad o un canal desde Red o Difusión. Ambos aparecen en el directorio público. Unirse como segunda cuenta. Vincular solo grupos de prueba, ya que los miembros de la comunidad reciben la invitación. Comprobar que se respeta la aprobación del grupo y que retirar permisos impide publicar.
4. En Mi perfil se encuentran los colores, la descarga de estados y el bloqueo de la aplicación. El menú de cada chat contiene su bloqueo independiente. Guardar las claves de prueba de forma segura. No hay restablecimiento remoto del PIN o patrón. La biometría requiere un método fuerte disponible y registrado en Android.
5. El gestor de contraseñas se restringe al servidor oficial. Validar por separado con una cuenta de prueba y un proveedor compatible, por ejemplo el Gestor de contraseñas de Google. El guardado se elige al entrar. La recuperación tras reinstalar depende del proveedor y su sincronización.

## Evidencia y límites

| Área | Evidencia automatizada | Validación pendiente en teléfono |
|---|---|---|
| Estados | Se aceptan 300 puntos de código Unicode y se rechaza el exceso. Editor probado con emojis. Texto equilibrado con espacio para reacciones. | Tamaños de pantalla, fuentes, teclado y accesibilidad. |
| Música | La sesión Media3 conserva la intención de reproducir al retirar la tarea, se pausa por interrupción y se cierra sin cola. Se probó una entrada corrupta de biblioteca. | Sonido continuo al cambiar de chat, minimizar, apagar pantalla y usar Bluetooth. La prueba simulada no decodifica audio. Los reproductores web externos son independientes. |
| Navegación | Cinco pestañas, geometría del contenido y apertura de Red en Android simulado. El desenfoque de fondo usa Android 12 o posterior. | Contraste, rendimiento y pantallas pequeñas. |
| Multimedia | Transferencia de PNG, MP3 y MP4 reales, caché local y caducidad. Objetivo de 192 MiB y limpieza por antigüedad de 24 h. | Precarga con ahorro de batería, reproducción y galería. Abrir al instante requiere que se haya completado la descarga. |
| Red | Roles, altas, bajas, vinculación y revocación probados en Node. | Recorrido con dos dispositivos. |
| Difusión | Seguimiento, publicaciones, reacciones, persistencia, avisos SSE y reconexión. Prueba Android de destino y deduplicación. | Entrega de avisos en diferentes fabricantes. Depende del servicio de conexión y permisos. |
| Colores | Selector RGB, persistencia y restauración de la paleta. | Contraste de combinaciones elegidas, fondos y estilos existentes. |
| Credenciales | La pantalla de entrada arranca y programa las actualizaciones. El modo local migra contraseñas a PBKDF2 con sal. | Guardar, cancelar, cerrar sesión y recuperar después de reinstalar con Google. |
| Bloqueo de app | Retorno desde segundo plano, configuración y comprobación de PIN, rechazo de clave incorrecta y verificación del orden del patrón. | Huella real, dibujo táctil, llamadas y recuperación tras reiniciar el dispositivo. |
| Bloqueo de chat | Entrada protegida sin marcar leído, aislamiento por cuenta, notificación genérica sin acciones y visibilidad secreta. | Pantalla bloqueada, burbujas y notificaciones de fabricante. |

El bloqueo controla la interfaz. No añade cifrado de extremo a extremo ni cifra el historial en disco. El guardado de credenciales no sustituye al inicio de sesión del servidor.

## Reproducción de pruebas

- JDK 17, Gradle 8.7 y Android SDK 34. Ejecutar `NUMERO_VERSION=296 ASUNA_PRUEBA=1 gradle assembleDebug testDebugUnitTest --max-workers=3`. Pasaron 32 pruebas JVM y Robolectric, sin omisiones.
- `node servidor/prueba.js` pasó 229 comprobaciones. `node --test servidor/prueba-grupo.js servidor/prueba-premium.js` pasó dos pruebas de integración. La segunda requiere FFmpeg.
- Una base temporal creada con el servidor del commit inicial conservó sesión, cuenta, grupo, mensaje y estado al abrirla con el servidor nuevo. No se probó una actualización de datos Android reales.
- Se verificó con apksigner la firma v2 y la igualdad del certificado con la APK oficial 1.295. Se preservó Actualizador.kt. Quedan por validar en el teléfono la instalación limpia, la actualización directa, la reinstalación, el reintento de descarga, la bóveda y llamadas reales antes de publicar.

## Cambios

- `4258aed` incorpora servidor, permisos y pruebas.
- `6da3495` integra las pantallas, estados, música, colores y credenciales.
- `79172f0` incorpora bloqueo de aplicación y chats, además de privacidad en notificaciones.
- `987c47a` completa los controles de Media3, avisos al reconectar, caché y pruebas de regresión.

SHA-256 del APK de prueba

`2a0db735e4c6528a8cba45fc66a4b440aa0d8186dfbc96319670ee8c10864dfc`
