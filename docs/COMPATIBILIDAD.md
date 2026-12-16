# Política de compatibilidad de AsunaChat

Cada versión debe partir de la última versión oficial e incluir las mejoras anteriores. No retirar funciones sin autorización. Mantener identificador de paquete, firma de actualización y versionCode creciente. No borrar datos ni preferencias al actualizar; migrar esquemas de forma compatible.

## Puerta de publicación

- Compilar y probar una APK separada antes de publicar.
- Verificar instalación nueva, reinstalación y actualización directa desde versiones anteriores con datos existentes.
- Verificar búsqueda automática, descarga en segundo plano, reintento al recuperar red y confirmación de instalación cuando Android la requiera.
- Verificar chats, grupos, estados, llamadas, música, solicitudes, bóveda, descargas y controles de acceso existentes.
- Conservar historial y respaldo de versiones estables. No publicar con regresiones conocidas.
- Las pruebas manuales pendientes no cuentan como aprobadas.

## Mejoras autorizadas pendientes

Estados: límite y espacio para reacciones; música en segundo plano; navegación flotante; caché de estados; Red; Difusión; personalización de colores; Credential Manager; bloqueo de app; bloqueo por chat y privacidad de notificaciones.
