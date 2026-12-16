# Asuna Security — diseño pendiente de implementación

Estado: NO implementado. No mostrar aviso E2EE ni publicar como cifrado.

## Arquitectura
- Evaluar libsignal oficial, licencia AGPLv3 y compatibilidad Android API 26 y ARM32/64 antes de fijar dependencia.
- Identidades por dispositivo, preclaves firmadas y de un solo uso, sesiones autenticadas y persistentes; almacenamiento privado protegido por Android Keystore. El servidor nunca recibe claves privadas.
- Versionar sobres cifrados y registrar capacidades por dispositivo. Impedir downgrade silencioso y envío en claro en conversaciones protegidas. Verificación de identidad y aviso de cambios de clave.
- Mantener historial anterior identificado como no cifrado de extremo a extremo. No destruir datos durante migración. Definir recuperación, revocación y dispositivos múltiples.
- Archivos cifrados en cliente con AEAD y claves transportadas dentro del mensaje protegido; no guardar miniaturas ni notificaciones en claro en servidor. Grupos requieren gestión de membresía y rotación de claves. IA y bots son destinatarios explícitos con acceso al contenido; no prometer privacidad frente a ellos. Llamadas requieren revisión separada.
- TLS obligatorio en producción; revisar autenticación, autorización y metadatos.

## Criterios de aceptación
- Dos clientes intercambian mensajes, incluso fuera de línea, fuera de orden y tras reinicio.
- Servidor y almacenamiento de archivos no contienen texto ni claves privadas de mensajes protegidos.
- Manipulación, repetición, sustitución de identidad y downgrade se detectan o rechazan según protocolo.
- Revocación, cambio de dispositivo, migración y grupos probados sin pérdida de historial.
- Pruebas API 26 y Android recientes, ARM32/64, rendimiento y revisión independiente antes de publicar.

No activar cifrado parcial en producción ni afirmar equivalencia con WhatsApp sin auditoría.
