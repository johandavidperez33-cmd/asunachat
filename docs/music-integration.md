# Asuna Music: integración experimental

Candidato: InnerTubeX v0.13.1 (GPL-3.0), https://github.com/MetrolistGroup/innertubex. API no oficial; verificar términos de YouTube y compatibilidad de licencia antes de distribuir.

## Alcance
Conservar PanelMusica, MiniMusica, ServicioMusica y Media3; no modificar Musica.kt (estados y notas). No cambiar servidor ni publicar APK desde esta rama.

## Validación previa
Resolver la dependencia fijada en un proyecto aislado; comprobar metadatos Kotlin, SDK y Java antes de actualizar Gradle de Asuna. No desactivar validaciones de compatibilidad. No almacenar credenciales ni URLs firmadas en logs.

## Aceptación
- Búsqueda por título y artista; portadas y resultados correctos.
- Reproducción autorizada, pausa, siguiente, anterior y seek; gestionar errores sin bloquear UI.
- Favoritos persistentes, navegación entre pestañas y pausa durante llamadas.
- Probar pérdida de conexión, recuperación y cambio de cuenta.
- Compilar y ejecutar pruebas antes de fusionar. Validar en dispositivo Android.

Estado: evaluación documental; no hay integración funcional ni pruebas ejecutadas.
