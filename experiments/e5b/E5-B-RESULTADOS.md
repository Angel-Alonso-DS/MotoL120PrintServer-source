# E5-B: cola durable, custodia en archivo y autorización por cliente

2026-12-13, rama `e5b-queue` desde `e5a-image-render` (`079153f`). Solo host: sin ADB, teléfono, impresora ni HTTP. **Nada de E5-B se ha ejecutado en Android ni ha transmitido a un dispositivo real.**

## Diseño

- [`FileCustody`](src/org/motoprint/e5b/FileCustody.kt): PRN en un directorio privado inyectable y una fila por archivo en SQLite propio. `store` escribe `<job>.part` calculando SHA-256, hace fsync, renombra, sincroniza el directorio y después inserta la fila. `verify` lee por bloques; `openForTransfer` entrega un solo stream por trabajo e instancia. Borrado: primero la fila, después el archivo.
- [`LanQueueAuthority`](src/org/motoprint/e5b/LanQueueAuthority.kt): base v1 propia con comprobación estricta del esquema, triggers, sin `DELETE` e índices de sesión y ejecución exclusivas. Reutiliza `UsbContracts`, `FacadeUsbPort` y `EpsonSelector` de E2-P4. El puerto y el transporte son privados.
- `TransferController` recibe `maxJobBytes` (por defecto 1.674.316). E5-B usa 32 MiB y 60 s de tiempo de espera por escritura. Sigue copiando el PRN a memoria y verificando el hash antes de abrir el USB.

| Estado | Cómo se llega | PRN |
|---|---|---|
| `QUEUED` | subida autenticada (es el consentimiento), ligada a la sesión y su `device_key` | se guarda |
| `RESERVED`, `STARTED` | worker, tras `verify()` | se guarda |
| `COMPLETED` | transferencia sin error | se borra |
| `UNCERTAIN` | cualquier fallo después de `STARTED`, o quedar `RESERVED`/`STARTED` al abrir otra sesión; detiene la cola | se guarda hasta `acknowledge` |
| `VOID` | sesión nueva, revocación o archivo desaparecido al iniciar | se borra |
| `REJECTED` | `verify()` falla o el dispositivo no es el de la sesión; sin reserva ni apertura | se borra |

API para E5-C: `pair`, `revoke`, `openSession`, `enqueue(origen, token, longitud, flujo)`, `runNext`, `acknowledge`, `queueStopped`, `result`.

## Decisiones tomadas al implementar

- Cualquier fallo tras `STARTED` es `UNCERTAIN`, aunque no se haya escrito nada (por ejemplo, `claim` rechazado). Es conservador y sigue a E2-P4.
- Sin dispositivo o sin permiso, el trabajo sigue `QUEUED` (`WAITING`) y bloquea la FIFO.
- Reconectar la L120 cambia su `device_key`: los trabajos de la sesión se rechazan uno a uno, y las subidas se siguen aceptando con la clave antigua hasta abrir otra sesión (lo que anula la cola). E5-C debe avisarlo.
- `REJECTED` borra el PRN; `acknowledge` también (es la revisión).
- `enqueue` exige la longitud declarada; más o menos bytes se rechazan. Un fallo de disco devuelve `UNAVAILABLE`, uno del flujo del cliente `BAD_UPLOAD`.
- Los fallos de autenticación se cuentan por origen en memoria (5 por defecto) y se olvidan al abrir sesión o reiniciar.
- No hay cierre de sesión explícito: una sesión nueva cierra la anterior.
- Tras un fallo o commit ambiguo de la base, la instancia queda bloqueada hasta reiniciar.

## Pruebas

`tools/test.sh`: código 0, 17 casos más las comprobaciones de separación (Q00 es el límite de `Core.kt`; Q01–Q10 las pedidas; Q11 en el script; Q12 el esquema). Variables de E2-P4: `TEST_DIR`, `KOTLIN_HOME`, `JAVA_HOME`, `SQLITE_JDBC`, `SLF4J_API`. Salida literal, salvo la ruta local del `.jar`:

```
Q00 TransferController keeps 1674316 by default and accepts a larger limit when told PASS
SLF4J(W): No SLF4J providers were found.
SLF4J(W): Defaulting to no-operation (NOP) logger implementation
SLF4J(W): See https://www.slf4j.org/codes.html#noProviders for further details.
WARNING: A restricted method in java.lang.System has been called
WARNING: java.lang.System::load has been called by org.sqlite.SQLiteJDBCLoader in an unnamed module (file:<sqlite-jdbc.jar>)
WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module
WARNING: Restricted methods will be blocked in a future release unless native access is enabled

Q01 FIFO, one job at a time, also with concurrent threads PASS
Q02 absent, wrong or revoked token; blocked origin; revocation is immediate PASS
Q03 restart: queued jobs of the previous session are void and their PRN removed PASS
Q04 RESERVED from a previous session: uncertain, queue stopped, acknowledge resends nothing PASS
Q04 STARTED from a previous session: uncertain, queue stopped, acknowledge resends nothing PASS
Q05 uncertain while sending (permission lost) stops the queue PASS
Q05 uncertain while sending (disconnection) stops the queue PASS
Q05 uncertain while sending (-1 by timeout) stops the queue PASS
Q05 uncertain while sending (exception) stops the queue PASS
Q05 uncertain while sending (claim refused) stops the queue PASS
Q06 limits: 32 MiB + 1, truncated, longer, empty and full queue leave nothing behind PASS
Q07 failures around every step of storing leave a coherent state PASS
Q08 PRN altered on disk: rejected before reserving, no open PASS
Q09 a 15 MB job: completed, one open, identical bytes, PRN removed PASS
Q10 another device than the session's: rejected without opening; absent or unpermitted waits PASS
Q12 schema: forbidden updates, inserts and deletes are refused; incompatible databases too PASS
LanQueueAuthority: 17 cases PASS
--- Q11 separation
External access to private QueueTransport: compilation rejected
External access to private port: compilation rejected
External access to internal matchingDigest: compilation rejected
Integrated artifact: no test, E2-P1, E2-P3 or PhysicalAuthority classes
LanQueueAuthority: no non-private USB members

```

Control de sensibilidad (en copias temporales, no versionado): seis protecciones desactivadas una a una —`verify`, anular `QUEUED`, detener la cola, revocación, comparar el dispositivo y reconciliar huérfanos— y en los seis casos una prueba falló.

### Suites anteriores tras el cambio de `Core.kt`

Todas terminaron con código 0: `e2c1/tools/test.sh`, `test-integrity.sh`, `test-real.sh`; `e2c2a`, `e2c2c/tools/test-integration.sh`, `e2c2c-r1`, `e2c2c-r2`, `e2d1`, `e2p1`, `e2p3/authority`, `e2p3/custody`, `e2p4`, `e2p4/dryrun`, `e2p4/print` y `e4-sim`. `e2p3/authority/test.sh` necesita `rg` en el `PATH`; sin él falla también sin este cambio.

## Android

[`AndroidLanQueue.kt`](android/src/org/motoprint/e5bandroid/AndroidLanQueue.kt) aporta la factoría, `AndroidSqlDriver`, fsync del directorio con `Os` y el host USB. El host es una **copia** del de E2-P4, que es privado de un archivo ligado a `PhysicalAuthority`. `compile.sh` comprueba antes de compilar que el bloque de la clase sea idéntico al original, salvo su nombre.

```sh
BUILD_DIR=<nuevo> KOTLIN_HOME=<kotlin> JAVA_HOME=<jdk> ANDROID_JAR=<android.jar> ANDROID_BUILD_TOOLS=<build-tools> \
  bash experiments/e5b/android/tools/compile.sh
```

El usuario ejecutó la compilación con android-36.1, build-tools 37.0.0, Kotlin 2.3.21 y OpenJDK 25.0.4+7. Salida literal:

```
USB host class identical to the E2-P4 original; one-character change detected
E5-B component compile, separation and dex min-api 24 PASS
```

Límite: stubs del SDK 36.1 con `--min-api 24`; no demuestra comportamiento en Android 7.

## Límites y riesgos

- Sin HTTP ni render en Android. El token viajará en claro: aceptado para la LAN doméstica.
- Persistencia probada con JDBC en el host; ni `AndroidSqlDriver` ni el fsync en Android. Las muertes de proceso se simulan con excepciones, no matando el proceso ni cortando la energía.
- Un trabajo de 32 MiB es un `ByteArray` de ese tamaño en el heap del Moto. No medido; si falta memoria después de `STARTED`, el trabajo acabará `UNCERTAIN` aunque no se haya enviado nada.
- `TransferController` es exclusivo por proceso: usar a la vez el flujo físico de E2-P4 dejaría el trabajo de la cola `UNCERTAIN`.

## Pendiente para E5-C

- Servidor HTTP, emparejamiento y revocación en la interfaz, apertura de sesión, hilo worker y servicio en primer plano con batería.
- Render en Android: el cliente sube imágenes y `enqueue` recibe PRN. Hay que **autenticar antes de renderizar** (hoy `enqueue` autentica al recibir el PRN) y renderizar a un archivo para conocer la longitud.
- `android:allowBackup="false"` (las bases guardan hashes de token; los PRN ya van a `noBackupFilesDir`).
- Medir memoria y tiempos en el Moto.
