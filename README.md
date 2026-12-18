# AsunaChat

App de chat (Android) con servidor propio: cuentas, chats privados, grupos con admins, fotos,
✓✓ leído, "escribiendo…", en línea, responder, borrar para todos y estados de 24 h (instantáneas).

- `servidor/` → servidor en Node 22, sin paquetes extra. Datos en `servidor/datos/` (base de datos + fotos).
  - Arrancar: `node servidor/servidor.js` (puerto 8200, o `PUERTO=...`).
  - Probar: `node servidor/prueba.js` (simula 3 personas; debe dar 🟢).
  - 📱 WhatsApp vinculado (`servidor/whatsapp.js`, solo el Owner): vincula su WhatsApp con código (como WhatsApp Web,
    sin historial) y cada chat de WhatsApp sale como un chat normal de AsunaChat, junto a los de siempre. Usa el paquete `baileys` (`npm install` en `servidor/`,
    lo hace `instalar.sh`). Prueba: `node --test servidor/prueba-whatsapp.js`.
  - Mudarse de servidor: copiar `servidor/` completa (con `datos/`) y arrancarla allá.
- `app/` → app Android (Kotlin). GitHub Actions la compila y la publica en la release `apk`.

_Prueba de actualización automática (17/12/2026, 2)._
