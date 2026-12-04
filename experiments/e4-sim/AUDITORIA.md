# E4-SIM — SQLite + ProfiledFake

## Veredicto

**GO para solicitar autorización de una prueba Android API 24 exclusivamente en este paquete de simulación.** No autoriza instalar o ejecutar ahora, R2 existente, USB físico ni impresión. El comportamiento conjunto no se ha ejecutado en Android; las mediciones de memoria y las inyecciones de fallos son host.

APK `e4-sim.apk`; SHA-256 `33d201c7ecb6b58b33b2f43305c8803b542bdb423871c29365b2bb3b5ef1562c`. Package `org.motoprint.e4sim.diagnostic`, versionCode 1, minSdk 24, targetSdk 28, compileSdk 36. Firma v2/v3, certificado de prueba SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`. Keystore generado `${TMPDIR}/moto-e4sim-final-v4/e4sim.keystore` es temporal, no está en el APK/repo; otra clave no actualiza una instalación previa. `E4SIM_KEYSTORE` acepta una clave compatible futura. Nunca desinstalar o borrar datos para sortear diferencias de firma sin una decisión independiente.

## Arquitectura e invariantes

SQLite es la única autoridad durable. Se compilan directamente Repository/AndroidSqlDriver y ValidatedSnapshot, TransferController y FakeUsbTransport de E2-C1 y ProfiledFake de R2; no JobEngine ni OneShot/SharedPreferences de R2. Las clases `org.motoprint.e3a` y `org.motoprint.e2c2cr2.ProfiledFake` se empaquetan como código compartido, sin acceso a las aplicaciones instaladas. Context/filesDir/databases corresponden a `org.motoprint.e4sim.diagnostic`. No se leen ni migran preferencias o bases de E3-A/E3-B/R1/R2.

Declaración humana e importación E1-B son pasos separados de la confirmación de reserva/simulación. La confirmación consume una única autorización en memoria: `reserve` commitea RESERVED, `markStarted` commitea STARTED, y solo entonces se construye y abre ProfiledFake. Si alguno de esos commits falla o es ambiguo, el fake no se abre. La instancia y el snapshot no sobreviven al reinicio. No hay transporte físico ni reintento automático.

El éxito requiere que TransferController complete y que el fake confirme un open/claim/release/close mediante sus contadores, longitud y SHA, comparación byte a byte, y contadores consistentes; el silencio de callbacks no es éxito. Solo entonces SQLite registra COMPLETED. Errores de transferencia producen UNCERTAIN si se puede confirmar el commit; si falla un checkpoint o terminal, se bloquea y no se intenta otra escritura con el repositorio latched. Una excepción después de commit se presenta incierta aunque la observación posterior pueda ser TERMINAL_CONSUMED. PREPARED recuperado queda en cuarentena, RESERVED/STARTED produce INTERRUPTED_UNCERTAIN y terminales quedan consumidos. La unicidad es por generación/base, no global para R2.

## Checkpoints

`readBytes` cuenta las lecturas reales desde `ValidatedSnapshot.open()`; el controlador de R2 lee el snapshot entero a memoria antes de abrir el fake, por lo que puede ser 1.674.316 aun cuando el fake falla pronto. `offeredHighWater` reproduce el máximo desplazamiento ofrecido a write, distinto del total leído. `acceptedBytes` suma únicamente retornos positivos válidos; `calls` cuenta intentos de write, incluidos negativos o excepciones; `totalBytes` es la longitud validada. Después de cada llamada fake se intenta `Repository.checkpoint` con read/accepted/calls reales. Una aceptación parcial positiva continúa con el resto, no vuelve a enviar los bytes aceptados. Un retorno negativo, cero o excepción termina el intento: no se reintenta; si una excepción impide conocer un efecto, accepted es solo el último valor confirmado y el resultado es incierto. El checkpoint no garantiza que no ocurra otra operación antes del siguiente commit.

## Pruebas host

Pasaron completo 103 llamadas/1.674.316 aceptados, parcial 205 llamadas/1.674.316, error cuarta llamada/49.152 aceptados, una apertura/cierre/release y bytes/hash. Se verificó STARTED durable al callback de apertura, ausencia de apertura si RESERVED o STARTED fallan antes/después de commit, 8 casos before/after de reserva/inicio/checkpoint/terminal, y checkpoints 52 y 103 before/after; fallo de checkpoint bloquea, cierra el fake y no intenta terminal. También pasaron dos coordinadores concurrentes, dos solicitudes en uno, snapshot ajeno, cierre/reapertura JDBC con STARTED incierto y sin retry. Las regresiones del núcleo SQLite y E3-A cubren importación/provisión, fallos before/after y sesión histórica; regresión R2 pasó perfiles y cancelación fake. No se ha matado un proceso Android ni probado cada llamada y fallo de dispositivo real.

Medición aislada JVM con fixture: heap antes 3.029.432 bytes; tras snapshot 22.155.432; antes del fake 23.094.576; máximo muestreado/final 40.778.224. La suite completa reportó máximo muestreado 73.426.224. No son picos, memoria nativa SQLite ni Android; ByteArray de snapshot, copia de TransferController y salida/lectura del fake pueden coexistir. El UI no ofrece cancelación durante esta simulación; una muerte de proceso deja STARTED incierto. Warnings: SLF4J sin provider, acceso nativo JDBC/JDK25, hsperfdata y apksigner.

## Auditoría estática

Manifiesto: solo Activity lanzadora, sin permisos, sharedUserId, procesos declarados, providers ni servicios; allowBackup=false. DEX sin `bulkTransfer`, `AndroidUsbOperations`, clases Android USB, Print Bridge ni backend físico; sí contiene nombres E2-C1 y ProfiledFake de R2 expresamente reutilizados. Cotejo API con metadata SDK local: 116 clases, 270 métodos, 10 campos, cero posteriores a 24, no resueltos o retirados. El SDK local no tiene android.jar API24 ni lint y el chequeo no prueba comportamiento dinámico ni reflexión. El reporte es limitado a 1 MiB, máximo tres bases y 64 MiB de inventario previo; se exige 8 MiB libres antes de reservar nombre. Llenar disco o informe puede bloquear y dejar archivos para revisión; no se borran automáticamente.

## Procedimiento Android posterior, sujeto a autorización específica

1. Revisar SHA/package, fuente y firma. Tras autorización, instalar solo el package E4-SIM por un medio aprobado sin USB físico ni borrar datos de otras aplicaciones. No ejecutar esa instalación durante esta etapa.
2. Inspeccionar inventario, declarar explícitamente una sesión y seleccionar E1-B por SAF. Comprobar 1.674.316 bytes/103 fragmentos/hash y PREPARED sin fake abierto. Seleccionar perfil completo, parcial o error.
3. Revisar el diálogo separado y, solo tras confirmación explícita, iniciar UNA simulación. Verificar en informe `reserved durable=true`, `started durable=true` antes de `fake_open_attempt`, checkpoints, bytes, cuentas de fake y estado terminal. La ausencia de un evento del informe no autoriza repetir.
4. Exportar el informe, terminar el proceso sin borrar datos y reabrir para observar recuperación. Una prueba PREPARED interrumpida requiere sesión independiente; STARTED/RESERVED recuperados son inciertos y no reanudables. El límite de 3 bases incluye intentos fallidos. No inducir corrupción ni almacenamiento lleno sin un plan/autorización separados.
5. Registrar versión exacta Android, hash APK, evidencia, duración y memoria muestreada. Ante discrepancia detener y conservar. No avanzar automáticamente a R2 ni a transporte físico.

No se usó ADB, no se instaló ni ejecutó ningún APK, no se accedió al Moto y no se modificaron R1/R2/E3-B ni se crearon commits.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
