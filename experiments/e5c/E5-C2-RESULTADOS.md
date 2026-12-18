# E5-C2: app de sesión LAN y ensayo sin envío

2026-12-13, rama `e5c2-app` desde `2b1a385`. Sin ADB, teléfono, impresora ni clave privada. La preparación se hizo en host; la [ejecución en el teléfono](#ejecución-en-dispositivo-2026-12-13) es posterior, **PASS**, y está al final.

## Cambios

- **Cierre de sesión.** `LanQueueAuthority.closeSession()` anula (`VOID`) lo que la sesión tenía en cola, borra esos PRN y cierra la sesión. Un trabajo `RESERVED`/`STARTED` termina normalmente; después no se reserva nada. No cambia el esquema. Prueba Q14.
- **Worker.** El hilo de render de `LanServer` hace ahora render → encolar → `runNext`, así que render y envío no se solapan. Se despierta al abrir sesión, tras cada subida y tras cada `acknowledge`; se detiene en el primer resultado que no sea `COMPLETED` o `REJECTED`. Prueba H12.
- **`GET /precheck`** (cookie y `X-MotoPrint`): `{ok, motivo}` en español para no emparejado, revocado, sin sesión, cola detenida (con el trabajo pendiente), cola llena y tamaño máximo (`?bytes=`). La página lo consulta antes de subir y otra vez si la subida falla. Un navegador revocado que pregunta no suma fallos para el bloqueo por IP. Prueba H11.
- **Consultas para la pantalla:** `recentJobs()` y `clients()`, de solo lectura.
- **App** [`org.motoprint.e5c.dryrun`](dryrun/app/): una Activity; holder de proceso con un hilo de control; `e5c2-events.db`; métricas por trabajo (decodificación, render, tamaño del PRN, pico de heap Java y nativo muestreado cada 25 ms, pico de RSS del proceso y batería).
- **Ensayo sin envío:** [`make-dryrun-queue.py`](dryrun/tools/make-dryrun-queue.py) genera una copia del `AndroidLanQueue.kt` de E5-B con la única llamada a `bulkTransfer` sustituida por una excepción `DRY_RUN`; [`check-host-identity.sh`](dryrun/tools/check-host-identity.sh) exige que la clase del host USB sea la de E2-P4 salvo esa línea.
- `chmod +x` a los cuatro `.sh` de E5-C1.

Los casos H01–H11 usan `LanServer(autoSend = false)` porque llaman a `runNext()` ellos mismos; las comprobaciones de H01–H10 no cambiaron. La app usa el valor por defecto (`true`).

## Build y auditoría

[`build.sh`](dryrun/tools/build.sh) empaqueta la `.so` y los XML del cross-build de E5-C1 comprobando sus SHA-256. [`audit-apk.py`](dryrun/tools/audit-apk.py) falla ante `bulkTransfer`, `controlTransfer`, `UsbRequest`, `HttpURLConnection`, `URL.openConnection`, SAF, otra biblioteca nativa, una `.so` distinta, o si faltan las llamadas USB permitidas o `ServerSocket`. La ubicación de las llamadas USB se comprueba con el `check-usb-calls.sh` de E2-P4-C, sin modificarlo.

El primer intento falló la auditoría por `URL.openConnection`: venía de `kotlin-reflect`, que `-include-runtime` empaqueta y nada usa. Se excluye con `-no-reflect`; la regla no cambió.

```sh
BUILD_DIR=<nuevo> KOTLIN_HOME=<kotlin> JAVA_HOME=<jdk> ANDROID_JAR=<android.jar> ANDROID_BUILD_TOOLS=<build-tools> \
NATIVE_LIB=<libmotoprint.so> GUTENPRINT_ASSETS=<directorio con xml.zip, xml-manifest.tsv y COPYING> \
E5C2_KEYSTORE=<keystore> E5C2_KEY_ALIAS=<alias> bash experiments/e5c/dryrun/tools/build.sh
```

con `E2_SIGN_STORE_PASSWORD` y `E2_SIGN_KEY_PASSWORD` exportadas.

Build de verificación, una vez superada la auditoría, con keystore temporal borrado junto con el APK (android-36.1, build-tools 37.0.0, Kotlin 2.3.21, OpenJDK 25.0.4+7). Se omiten los avisos de la JVM y el detalle de firma:

```
audit self-test: forbidden, missing and unexpected native entries are detected
dry-run queue: line 97 replaced, 99 other lines unchanged
USB host identical to the E2-P4 original except the transfer line; self-test rejects other differences
USB platform calls confined to org.motoprint.e5bandroid.AndroidUsbHost (getDeviceList also allowed in org.motoprint.e5c.dryrun.MainActivity)
dex=['classes.dex'] methods=9788 forbidden=[] missing=[] native=['lib/armeabi-v7a/libmotoprint.so']
assets/gutenprint/xml.zip sha256=b3191e88199f3820b8ee760fb87fd3f5b3a0ccc7eecddf3bf2edc00cc967f506
assets/gutenprint/xml-manifest.tsv sha256=4e9bb905c43a95605e6ab0444e423356382ade11bda02ec72ed2c9f79a50d339
assets/gutenprint/COPYING sha256=231f7edcc7352d7734a96eef0b8030f77982678c516876fcb81e25b32d68564c
lib/armeabi-v7a/libmotoprint.so sha256=373f5734a7f101fb583e107c814f92c3f13f94eb4381e5c1969114f0b3bafa2c
APK audit PASS
APK bytes=2364086 sha256=0a91177933c709dc450b6a295196c793da411110e20a16602ef9f85f757243df
E5-C2 dry-run build PASS
```

Único aviso del compilador: `BitmapRegionDecoder.newInstance(String, Boolean)` obsoleta desde API 31. El hash del APK es del build temporal y no sirve para instalar.

## Pruebas host

Las cuatro terminaron con código 0. Se omiten las líneas de aviso de la JVM y de SLF4J. `GP_WORK` es un prefijo de Gutenprint reconstruido fuera del repositorio.

`experiments/e5a/tools/test.sh`:

```
negative control: a deliberate leak is detected
--- AddressSanitizer, LeakSanitizer and UBSan
T00 nothing renders before render_init PASS
T01 zero, negative and huge dimensions and missing arguments are refused without output PASS
T02 unknown, fixed or unoffered settings are refused without output PASS
T03 a source failing at the start, halfway or at the end aborts, and the core stays usable PASS
T04 write errors and the output limit are reported PASS
T05 two renders of the same input are identical PASS
T06 a landscape image equals its clockwise rotation, whatever the band size PASS
T07 fit: inside the imageable area, proportions kept, centred, rotated when landscape PASS
T08 30 renders, ending well or badly, under LeakSanitizer PASS
render_core: 9 cases PASS
--- plain build
T00 nothing renders before render_init PASS
T01 zero, negative and huge dimensions and missing arguments are refused without output PASS
T02 unknown, fixed or unoffered settings are refused without output PASS
T03 a source failing at the start, halfway or at the end aborts, and the core stays usable PASS
T04 write errors and the output limit are reported PASS
T05 two renders of the same input are identical PASS
T06 a landscape image equals its clockwise rotation, whatever the band size PASS
T07 fit: inside the imageable area, proportions kept, centred, rotated when landscape PASS
heap in use after 5 rounds: 8121376 bytes; growth over 40 more rounds (120 renders): 176 bytes
T08 heap does not grow across repeated renders PASS
render_core: 9 cases PASS
--- img2prn and to-ppm.sh
ok bytes=1532399 source=90x120 dpi=360x360 rotated=0 passes=1 image_pt=587x783 at 12,0 area_pt=594x783
img2prn: deterministic; existing, truncated, non-PPM, empty and bad-option inputs refused PASS
list-options: driver=escp2-l120 PageSize=Letter parameters=338
E5-A host tests PASS
```

`experiments/e5b/tools/test.sh`:

```
Q00 TransferController keeps 1674316 by default and accepts a larger limit when told PASS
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
Q13 precheck mirrors enqueue and has no effects PASS
Q14 closing the session voids what is queued, lets the job being sent finish and sends nothing else PASS
LanQueueAuthority: 19 cases PASS
--- Q11 separation
External access to private QueueTransport: compilation rejected
External access to private port: compilation rejected
External access to internal matchingDigest: compilation rejected
Integrated artifact: no test, E2-P1, E2-P3 or PhysicalAuthority classes
LanQueueAuthority: no non-private USB members
```

`experiments/e5c/tools/test.sh`:

```
H01 malformed requests, oversized head, missing length, chunked, unknown method and route PASS
H02 upload without cookie, revoked, foreign Origin or no own header: refused without reading the body PASS
H03 stopped, full, no session or body too large: refused without reading the body PASS
H04 pairing: right, expired, reused, five failures, none without the button, cookie attributes PASS
H05 header and body timeouts; a third simultaneous client is refused PASS
H06 pair, upload, 202, RENDERING, QUEUED, COMPLETED with the fake renderer and the mock port PASS
H07 a failed render queues nothing and leaves the state visible PASS
H08 status shows nothing of another client PASS
H09 GET /status without Origin works for its client; a foreign Origin or no own header does not PASS
H10 POST /pair and /upload without Origin: 403 without reading the body PASS
H11 /precheck says in words why an upload would be refused, and changes nothing PASS
H12 one worker renders and sends: nothing overlaps, acknowledge resumes, nothing is sent after closing PASS
LanServer: 12 cases PASS
--- native
N01 the RGB file source is re-readable in any order and refuses what does not match PASS
N02 the eight EXIF orientations print as their reference rotations, whatever the band size PASS
N03 the output limit holds in every orientation; unknown orientations are refused PASS
N04 JNI on the host: renders, never overwrites and leaves no output on failure PASS
N04 the JNI output is byte-identical to img2prn with the same profile PASS
E5-C1 host tests PASS
```

`experiments/e5c/dryrun/tools/test.sh`:

```
dry-run queue: line 97 replaced, 99 other lines unchanged
USB host identical to the E2-P4 original except the transfer line; self-test rejects other differences
transformer refuses zero, two or commented calls and source-tree output PASS
audit self-test: forbidden, missing and unexpected native entries are detected
E5-C2 dry-run host checks PASS
```

La última línea de `e5c/tools/test.sh` conserva el nombre «E5-C1».

Controles sobre copias temporales, no versionados: seis protecciones desactivadas una a una (cerrar la sesión de la cola, despertar al revisar, anular al cerrar, un solo hilo, no contar al revocado, motivo de tamaño) y en todas falló una prueba. La suite del servidor pasó 96 ejecuciones, 8 en paralelo.

## Límites

- La app (Activity, holder, métricas, permiso, IP por Wi-Fi) no tiene pruebas automáticas: lo observado en el dispositivo es solo el recorrido descrito al final.
- "0 bytes" significa que el APK no contiene `bulkTransfer` ni `controlTransfer` (análisis estático). `openDevice`, `claimInterface` y `releaseInterface` sí son operaciones USB reales.
- No hay servicio en primer plano: Android puede terminar el proceso con la app en segundo plano. La pantalla queda encendida mientras haya sesión.
- Si la L120 falta o no hay permiso al enviar, el trabajo queda `QUEUED` hasta la siguiente subida o revisión; no hay reintento por tiempo.
- Detener la sesión no interrumpe un render en curso: su resultado se descarta, y el primer render de una sesión nueva espera a que termine.
- Un `VOID` provocado a mano solo alcanza a una subida todavía en render. El `VOID` de un trabajo ya en cola está probado en host (Q14, H12): el worker lo envía en cuanto lo encola.
- Los picos de memoria son muestreados y pueden perder un máximo breve.
- `e5b/android/tools/compile.sh` y `e5c/android/tools/compile.sh` no se volvieron a ejecutar; `build.sh` compila las mismas fuentes, con la cola sin envío.

## Procedimiento propuesto en el teléfono

Escrito antes de la ejecución; lo ocurrido está en la sección siguiente. Impresora **sin papel** en todo momento. Ante un resultado distinto del esperado, detenerse y conservar el estado; no desinstalar ni borrar datos.

1. **Build definitivo** con la clave local de pruebas. Anotar tamaño y SHA-256 del APK y la huella del certificado (fuera de Git).
2. **Preflight ADB de solo lectura:** `adb devices -l`; `getprop ro.build.version.sdk` (24) y `ro.product.cpu.abi` (`armeabi-v7a`); `am get-current-user`; `pm list packages org.motoprint` (no debe estar `org.motoprint.e5c.dryrun`); `pm list packages -d` (Print Bridge sigue desactivada; no reactivarla); `dumpsys print` sin trabajos activos; `dumpsys battery`; `df /data`; `ip addr show wlan0`.
3. **Impresora:** L120 encendida, por OTG, **sin papel** y sin trabajos de otros equipos.
4. **Instalación:** verificar el SHA-256 local, `adb install <apk>` (sin `-r`) y comparar `adb exec-out cat <ruta de pm path> | sha256sum`. Si difiere, detenerse.
5. **Arranque:** abrir la app, esperar «Listo», pulsar **Iniciar sesión**, conceder el permiso USB sin marcar «predeterminado» y anotar `http://IP:8620`.
6. **Emparejar:** pulsar **Emparejar**; en el celular del usuario, en la misma Wi-Fi, abrir la dirección y escribir el código antes de 2 minutos.
7. **Foto propia de cámara:** enviarla. Esperado: `RENDERING` → `QUEUED` → `UNCERTAIN` (`DRY_RUN`). `QUEUED` dura un instante: se comprueba en el registro (`QUEUED upload=…` seguido de `RUN … status=UNCERTAIN`).
8. **Segunda subida:** la página debe decir que la cola está detenida e indicar el trabajo pendiente.
9. **Revisar** ese trabajo en el Moto y enviar otra vez: debe aceptarse y llegar a `UNCERTAIN`. **Revisar** también este.
10. **Detener durante el render:** enviar y, mientras la página muestra «Preparando», pulsar **Detener sesión**. Esperado: `VOID upload=…`, `SESSION_CLOSED`, ningún trabajo nuevo ni `RUN` posterior. Si el render terminó antes de pulsar, revisar el trabajo e intentarlo una vez más: en este APK no se puede enviar nada.
11. **Revocar:** **Iniciar sesión** de nuevo, recargar la página en el celular, pulsar **Revocar** sobre su cliente e intentar enviar. Esperado: «Este navegador fue revocado…» y ningún trabajo nuevo. **Detener sesión**.
12. **Evidencias,** fuera de Git y con permisos restringidos: hashes; salidas del preflight; `databases/` (`e5b-queue.db`, `e5b-custody.db`, `e5c2-events.db` y sus journals) con `adb exec-out run-as org.motoprint.e5c.dryrun cat databases/<archivo>`; logcat; capturas de los dos teléfonos; métricas de decodificación, render, tamaño del PRN, memoria y batería (salen de `e5c2-events.db`). **La foto del usuario no se publica**; el registro contiene direcciones IP.

**Criterios de PASS,** todos:

- El APK instalado tiene el SHA-256 construido.
- El emparejamiento funciona desde el navegador real.
- Cada trabajo enviado: `status=UNCERTAIN opens=1 writes=1 accepted=0 error=WRITE:DRY_RUN…`, con `RENDERED … native_code=0` y `prn_bytes` mayor que cero.
- La segunda subida se rechaza con el motivo de cola detenida y no crea trabajo.
- Tras **Revisar**, la siguiente subida se procesa.
- Al detener durante el render no aparece trabajo ni `RUN` para esa subida.
- El navegador revocado recibe el motivo de revocación y no crea trabajo.
- Ninguna fila de `execution_results` tiene `accepted_bytes` distinto de 0.
- La L120 no hace ruido ni cambia sus luces (observación del usuario).
- Sin cierres de la app: mismo PID en el registro y ningún `FATAL EXCEPTION` del paquete en logcat.

Las métricas se registran sin umbral. Un PASS no demuestra envío, papel ni color.

## Ejecución en dispositivo (2026-12-13)

**Resultado: PASS**, en modo ensayo sin envío (0 bytes del trabajo aceptados). Datos aportados por el usuario, que hizo la ejecución.

### APK e instalación

- APK `org.motoprint.e5c.dryrun`: 2.364.088 bytes, SHA-256 `c466bab7900479f5b2291418d5d89e35b199d2042131e2804ba579659b43d4fe`.
- Certificado de prueba local `<HUELLA_CERTIFICADO_LOCAL>` (no es de distribución).
- Instalado solo para el usuario 0, con el hash verificado.
- Print Bridge desactivada; L120 sin papel.

### Recorrido

- Sesión, permiso USB y servidor en el puerto 8620, en una IP privada de la LAN; emparejamiento por código.
- 4 trabajos renderizados (`native_code=0`) y procesados en `DRY_RUN`: `UNCERTAIN`, `opens=1`, `writes=1`, `accepted=0`, limpieza `OK`.
- Cola detenida con un motivo legible (`PRECHECK_REFUSED`); la revisión la reanudó.
- Detener la sesión durante el render dejó la subida en `VOID`, sin encolar.
- Revocación inmediata, con el mensaje «Este navegador fue revocado».
- Un segundo cliente, desde otra IP privada de la LAN.
- La sesión que quedó abierta por el cierre forzado quedó `CLOSED` al pulsar **Iniciar sesión** (`openSession()`), no al abrir la app.

### Cierres de la app

- Primera ronda: mismo PID en los eventos 1–64 y ningún `FATAL` en el logcat de 21:31 a 21:40.
- El cambio de PID entre rondas lo causó el `am force-stop` deliberado de la extracción de evidencia, no un fallo.
- Segunda ronda: mismo PID en los eventos 65–79; no se capturó logcat.

### Observación humana

La L120 no hizo ruido ni cambió sus luces, según el usuario. Sin papel.

### Métricas de render en el Moto

| Entrada | Decodificación | Render | PRN | Memoria |
|---|---|---|---|---|
| Imágenes pequeñas (466×659 a 724×1024; captura de 720×1512) | 73 a 213 ms | 7,8 a 14,2 s | 2,3 a 5,5 MB | RSS pico 85 a 90 MB |
| Foto de cámara 3264×2448 (JPEG de 1,59 MB) | 1,7 s | 23,6 s | 17.752.308 bytes | pico Java 30 MB y nativo 43 MB; RSS 98 MB |

Batería: alrededor de un 1 % por cada 10 minutos de sesión con la pantalla encendida.

### Hallazgos para E5-D

1. El render continúa después de detener la sesión: no envía nada, pero gasta CPU.
2. `ExifInterface` registra avisos con PNG en Android 7.
3. La orientación EXIF 6 no se ha probado en el dispositivo: la foto era apaisada (`orientation=1`).

### Evidencia privada (no versionada)

Bases, capturas de los dos teléfonos y logcat de la primera ronda. SHA-256 de las bases de la segunda ronda:

| Base | SHA-256 |
|---|---|
| `queue` | `f8f9c3ec994424abbad9898dd7850cd995e4396e0f1e0453485f4179f2059a69` |
| `events` | `9c1a08304785edf7b88fc92000e2fc0a4cbfd54e47d35aee0ba87eaeb47496b6` |
| `custody` | `dec6d34c67aebbfd55e95f0a24b99d6989cca06486b128343d55bb6db68ba380` |

### Límites

`open`, `claim`, `release` y `close` son operaciones USB reales; los 0 bytes del trabajo lo son por construcción. El ensayo no prueba entrega de datos, impresión ni color.
