# E3-B — diagnóstico SQLite aislado

## Veredicto

**GO para solicitar autorización de instalación y pruebas controladas exclusivamente de E3-B.** No se autoriza instalar ahora ni se afirma compatibilidad funcional Android. No autoriza USB físico, impresión ni integración R2. La inicialización real del archivo reservado y las demás operaciones deben demostrarse en Android mediante el procedimiento inferior.

APK `e3b-diagnostic.apk`; SHA-256 `b47aaef08fe79f06cf8e41820a571131f0a683c3936b91ba6ce88670de9b379b`. Package `org.motoprint.e3b.diagnostic`, versionCode 1, minSdk 24, targetSdk 28, compileSdk 36. Firma v2/v3 verificada, certificado de prueba SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`. El keystore de prueba generado para este artefacto queda en `${TMPDIR}/moto-e3b-final-v2/e3b.keystore`, no se incluye en el APK ni repo y puede desaparecer; una compilación con otra clave no podrá actualizar una instalación existente. `E3B_KEYSTORE` permite elegir explícitamente una clave compatible futura. No desinstalar ni borrar datos para sortear diferencias de firma.

## Arquitectura y aislamiento

El manifiesto declara solo Activity lanzadora, sin permisos, `sharedUserId`, procesos compartidos, proveedores ni servicios. `allowBackup=false`. Context, archivos de base, lock e informe corresponden al paquete E3-B; se comprueba el package antes del trabajo. El código no construye rutas ni accede a almacenamiento privado de E3-A, R1, R2 o Print Bridge. Las fuentes E3-A de utilidades se compilan **dentro** del APK; el nombre Java `org.motoprint.e3a` no es una conexión a la app instalada. No hay backend físico, bulkTransfer, permisos USB ni impresión.

Se reutilizan `Repository`, esquema y `AndroidSqlDriver` del núcleo, y de E3-A el `SessionDatabase` con reserva exclusiva de archivo, `NO_LOCALIZED_COLLATORS`, handler no destructivo, control de corrupción, bloqueo de procesos cooperantes, inventario y flujo de autorización. `MainActivity` es propia de E3-B. `HistoryPolicy` separa la recuperación informativa del permiso: los resultados de bases antiguas del mismo E3-B se observan en solo lectura y siempre quedan bloqueados para reanudar. Las observaciones usan varias consultas sin transacción de lectura compartida, por lo que no son una instantánea atómica. No se leen bases de otros paquetes.

El flujo requiere inventario y declaración explícita; SAF selecciona E1-B para importar. `DiagnosticRunner.prepare` comprueba 1.674.316 bytes, 103 fragmentos de hasta 16.384 y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`, además de comparación exacta con el archivo releído. Termina PREPARED y conserva el snapshot únicamente en el proceso actual. El botón de reserva requiere confirmación distinta e irreversible; no hay reintento automático. Después de reiniciar, PREPARED recuperado queda en cuarentena y RESERVED se informa como INTERRUPTED_UNCERTAIN; ni el ticket ni la autorización sobreviven.

Límites: máximo tres bases, 64 MiB de inventario previo, 8 MiB libres exigidos antes de reservar nombre, patrón 1.674.316 bytes y fragmentos 16.384; informe append-only máximo 1 MiB. Si el informe se llena o no puede escribirse, se bloquea antes de reservar cuando sea posible; una escritura fallida después del commit deja el resultado durable consumido o incierto y no habilita retry. La última línea podría quedar parcial. Los umbrales no garantizan espacio durante toda la operación y no se eliminan archivos automáticamente. El report registra etapas, versiones, objetos, errores por tipos/causas, tiempo y muestras de heap; no son picos ni incluyen toda la memoria nativa.

## Pruebas host y auditoría

Pasaron la suite E3-B (reapertura JDBC de PREPARED y RESERVED, cuarentena, rechazo de reanudación y reserva única; límite de informe sin truncación), la suite E3-A compartida (inventario, exclusividad, corrupción simulada, bloqueo entre procesos, fallos y aislamiento de snapshots) y la del núcleo (fixture E1-B completo, 103 fragmentos, bytes idénticos, 35 fallos transaccionales, 10 de importación, corrupción y reapertura). Son pruebas JVM/JDBC y stubs, no ejecución Android ni garantía de preservación ante corrupción real. Warnings: SLF4J sin provider, acceso nativo JDBC/JDK 25 y contención temporal de hsperfdata.

Auditoría del APK final: no declara permisos ni tipos/operaciones USB, AndroidUsbOperations, bulkTransfer, Print Bridge o módulos R1/R2. DEX contiene utilidades `org.motoprint.e3a` empaquetadas; no depende de la aplicación E3-A. Herramienta de cotejo API con XML del SDK local: 115 clases, 250 métodos y 10 campos; cero posteriores a API 24, no resueltos o retirados. Compilado contra API 36.1; no hay android.jar API24 ni lint local, y la comprobación no cubre reflexión o semántica runtime.

## Procedimiento posterior sujeto a autorización

1. Revisar el hash y la fuente; transferir el APK mediante un medio aprobado sin USB físico. Instalar solo `org.motoprint.e3b.diagnostic`; verificar que no se ofrezca reemplazar E3-A y no borrar datos. No se autoriza instalación en esta etapa.
2. Abrir E3-B, inspeccionar sesiones, declarar una sesión experimental y seleccionar el PRN mediante SAF. La creación, provisión e importación ocurren en el worker; no aceptar aún la reserva.
3. Exportar informe y demostrar la secuencia específica de inicialización: `stage=creation_intent`, `stage=exclusive_open status=success reserved_size_before_open=0 create_flag=false no_localized_collators=true`, luego recuperación inicial `EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED`, `user_version=0` y `objects=[]`, y provisión confirmada. El primer evento procede de una verificación previa en código, no de una medición independiente del sistema. Si aparece android_metadata, recuperación distinta o error, detener y conservar los archivos.
4. Confirmar 103 fragmentos, longitud, SHA y reconstrucción. Tras aprobación explícita en la interfaz, solicitar la reserva una sola vez; exportar el informe. Cerrar y reiniciar el proceso; inspeccionar sesiones y comprobar `INTERRUPTED_UNCERTAIN` como observación y que no se habilite repetir la reserva.
5. Para probar PREPARED tras muerte de proceso se necesitaría una segunda sesión nueva expresamente autorizada: importar sin reservar, reiniciar y comprobar observación PREPARED_QUARANTINED y bloqueo de reanudación. Cada intento, incluso fallido, cuenta para el límite de tres; no borrar ni reinicializar bases para liberar cupo. Detener ante discrepancias.
6. Registrar versión real de Android, hash APK, tiempos/memoria y el informe exportado. Las pruebas de corrupción inducida requieren diseño y autorización separadas. No avanzar a integración R2.

Ningún APK se instaló o ejecutó, no se usó ADB ni se accedió al Moto G4. No se modificaron E3-A, R1, R2 o Print Bridge, ni se crearon commits.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
