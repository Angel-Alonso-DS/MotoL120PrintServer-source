# E5-D: impresión real por la LAN y correcciones del ensayo

2026-12-13, rama `e5d-print` desde `9fdd6da`. Sin ADB, teléfono, impresora ni clave privada. Las secciones anteriores son de host (2026-12-13). La app de impresión se ejecutó en el dispositivo el 2026-12-18: véase [Ejecución en dispositivo](#ejecución-en-dispositivo-2026-12-18).

## Correcciones del ensayo

- **Cancelar el render al detener la sesión.** `closeSession()` (y abrir una sesión nueva) activa un indicador de un byte (`RenderCancel`, un buffer directo). La fuente de filas [`rgb_source`](native/rgb_source.c) lo consulta antes de cada lectura y la decodificación de Android entre franjas. El render abortado no deja PRN, no se encola y se registra como `RENDER_CANCELLED`.
- **Un cambio en el núcleo de E5-A:** `render_set_cancel()`. Hacía falta porque al girar la imagen el núcleo sirve filas desde una banda ya en memoria sin consultar a la fuente; en una foto de cámara eso son varios segundos. Sin indicador se comporta como antes: la matriz de E5-A repetida da los mismos 18 tamaños y SHA-256.
- **EXIF solo en JPEG**, según la firma del archivo. La decisión está en `ImageFormat.orientation`, sin Android (H14).

El cambio nativo obliga a repetir el cross-build. Nueva `libmotoprint.so`: 1.505.060 bytes, SHA-256 `e3e89716484cca6b094db7f0d49a2788620e305fe6126c9ed92d1e66c1ee4e67`, misma auditoría (dos exportaciones). Los XML no cambian. El binario se guarda fuera del repositorio. El APK de ensayo instalado en E5-C2 corresponde a las fuentes anteriores.

## Variante de impresión

- `org.motoprint.e5c.print`, «E5-D Impresión LAN», encabezado «E5-D IMPRESIÓN REAL POR LAN — 1 HOJA CARTA — PARADA: APAGAR LA L120», con sus propias bases.
- **Un trabajo aceptado por sesión.** Desde la primera subida admitida, `/precheck` y `/upload` responden «Esta sesión ya tiene un trabajo; detén la sesión e inicia otra», y `/upload` sin leer el cuerpo. El cupo se toma al admitir la subida, antes de leerla, para que dos a la vez no pasen las dos; se devuelve si no llega al 202 (no es JPEG/PNG, cuerpo cortado) o si el render falla, se cancela o la cola rechaza el PRN. Un trabajo encolado lo consume, acabe como acabe. El límite lo fija la composición (`Variant.JOBS_PER_SESSION`): 1 en print, sin límite en el ensayo (H15, G03).
- La Activity y el holder pasaron a [`app/`](app/src/org/motoprint/e5c/app/), comunes a las dos apps; cada una aporta su manifiesto y [`Variant.kt`](print/app/variant/Variant.kt) (encabezado, texto inicial y nombre del registro). La pantalla se mantiene encendida además mientras haya un trabajo enviándose, aunque se detenga la sesión.
- [`make-dryrun-queue.py`](dryrun/tools/make-dryrun-queue.py) `--mode print`: exige una sola llamada a `bulkTransfer`, no toca el host USB y escribe `writeTimeoutMs = 60_000` en la composición. Ese ya era el valor por defecto de la cola, también en el ensayo; ahora consta. La salida de ensayo conserva su SHA-256 (`5cf14621…24e4`).
- [`check-host-identity.sh --print`](dryrun/tools/check-host-identity.sh): la clase del host USB es idéntica a la de E2-P4. [`check-composition.py`](print/tools/check-composition.py) (G): la cola de impresión y la de ensayo solo difieren en la línea de la transferencia y la del tiempo de espera.
- [`audit-apk.py --print`](dryrun/tools/audit-apk.py): `bulkTransfer` obligatorio, el resto como en el ensayo. Que solo lo llame la clase del host se comprueba en el jar con `check-usb-calls.sh --require-bulk` de E2-P4, sin modificarlo.
- [`print/tools/build.sh`](print/tools/build.sh), con `E5D_KEYSTORE` y `E5D_KEY_ALIAS`; los dos builds comparten [`app/tools/build-apk.sh`](app/tools/build-apk.sh).

## Builds de verificación

Cada uno una vez sobre las fuentes actuales, con keystore temporal borrado junto con el APK (android-36.1, build-tools 37.0.0, Kotlin 2.3.21, OpenJDK 25.0.4+7, NDK r30). Se repitió también el de ensayo porque comparte las fuentes de la app. Se omiten los avisos de la JVM y el de `newInstance` obsoleta. Los hashes son de builds temporales y no sirven para instalar.

`print/tools/build.sh`:

```
audit self-test: forbidden, missing and unexpected native entries are detected
print queue: line 50 replaced, 99 other lines unchanged
USB host identical to the E2-P4 original, no line excepted; self-test rejects any difference
dry-run queue: line 97 replaced, 99 other lines unchanged
G: print and dry-run queues differ only in the transfer line and the write timeout
USB platform calls confined to org.motoprint.e5bandroid.AndroidUsbHost (getDeviceList also allowed in org.motoprint.e5c.app.MainActivity)
bulkTransfer present in org.motoprint.e5bandroid.AndroidUsbHost and in no other class
APK signature verified (v2)
dex=['classes.dex'] methods=9810 forbidden=[] missing=[] native=['lib/armeabi-v7a/libmotoprint.so']
assets/gutenprint/xml.zip sha256=b3191e88199f3820b8ee760fb87fd3f5b3a0ccc7eecddf3bf2edc00cc967f506
assets/gutenprint/xml-manifest.tsv sha256=4e9bb905c43a95605e6ab0444e423356382ade11bda02ec72ed2c9f79a50d339
assets/gutenprint/COPYING sha256=231f7edcc7352d7734a96eef0b8030f77982678c516876fcb81e25b32d68564c
lib/armeabi-v7a/libmotoprint.so sha256=e3e89716484cca6b094db7f0d49a2788620e305fe6126c9ed92d1e66c1ee4e67
APK audit PASS
package: name='org.motoprint.e5c.print' versionCode='1' versionName='0.1' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
application: label='E5-D Impresión LAN' icon=''
APK bytes=2368182 sha256=764831bdeef0e3c8d4b014574b963121b0e9d26c051248d99bcd18a33e88b769
E5-D print build PASS
```

`dryrun/tools/build.sh`:

```
audit self-test: forbidden, missing and unexpected native entries are detected
dry-run queue: line 97 replaced, 99 other lines unchanged
USB host identical to the E2-P4 original except the transfer line; self-test rejects other differences
USB platform calls confined to org.motoprint.e5bandroid.AndroidUsbHost (getDeviceList also allowed in org.motoprint.e5c.app.MainActivity)
APK signature verified (v2)
dex=['classes.dex'] methods=9809 forbidden=[] missing=[] native=['lib/armeabi-v7a/libmotoprint.so']
assets/gutenprint/xml.zip sha256=b3191e88199f3820b8ee760fb87fd3f5b3a0ccc7eecddf3bf2edc00cc967f506
assets/gutenprint/xml-manifest.tsv sha256=4e9bb905c43a95605e6ab0444e423356382ade11bda02ec72ed2c9f79a50d339
assets/gutenprint/COPYING sha256=231f7edcc7352d7734a96eef0b8030f77982678c516876fcb81e25b32d68564c
lib/armeabi-v7a/libmotoprint.so sha256=e3e89716484cca6b094db7f0d49a2788620e305fe6126c9ed92d1e66c1ee4e67
APK audit PASS
package: name='org.motoprint.e5c.dryrun' versionCode='1' versionName='0.1' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
application: label='E5-C2 LAN sin envío' icon=''
APK bytes=2368182 sha256=90dc120a82925cda6a507b19ee36aaebd88fe406c271ad069dcef220836e9e75
E5-C2 dry-run build PASS
```

## Pruebas host

Las cinco suites terminaron con código 0. Tras el límite por sesión se repitieron las de E5-C1, ensayo y print; las de E5-A y E5-B no cambiaron de fuentes. Se omiten las líneas de aviso de la JVM y de SLF4J.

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
H13 closing the session in the middle of a render aborts it at once: no file, no job PASS
H14 EXIF orientation is only asked of a file that starts as a JPEG PASS
H15 one job per session: a second upload is refused unread, in words; a new session accepts one PASS
LanServer: 15 cases PASS
--- native
N01 the RGB file source is re-readable in any order and refuses what does not match PASS
N02 the eight EXIF orientations print as their reference rotations, whatever the band size PASS
N03 the output limit holds in every orientation; unknown orientations are refused PASS
N05 a raised cancel flag aborts the render at the next row, in the source and in the core PASS
N04 JNI on the host: renders, never overwrites and leaves no output on failure PASS
N06 JNI cancel in the middle of a render: full=3144ms, stopped 2ms after the flag, no file PASS
N04 the JNI output is byte-identical to img2prn with the same profile PASS
E5-C1 host tests PASS
```

`experiments/e5c/dryrun/tools/test.sh`:

```
dry-run queue: line 97 replaced, 99 other lines unchanged
dry-run output identical to the reference SHA-256 PASS
USB host identical to the E2-P4 original except the transfer line; self-test rejects other differences
transformer refuses zero, two or commented calls and source-tree output PASS
audit self-test: forbidden, missing and unexpected native entries are detected
E5-C2 dry-run host checks PASS
```

`experiments/e5c/print/tools/test.sh`:

```
print queue: line 50 replaced, 99 other lines unchanged
G01 print mode keeps the only bulkTransfer call and sets the 60 s write timeout PASS
USB host identical to the E2-P4 original, no line excepted; self-test rejects any difference
dry-run queue: line 97 replaced, 99 other lines unchanged
G: print and dry-run queues differ only in the transfer line and the write timeout
G02 print mode refuses zero, two or commented calls, a missing composition and unknown modes PASS
G03 one job per session in the print app, no limit in the rehearsal PASS
audit self-test: forbidden, missing and unexpected native entries are detected
E5-D print host checks PASS
```

Controles sobre copias temporales, no versionados: diez protecciones desactivadas una a una (cancelar al cerrar, EXIF solo en JPEG, indicador en el núcleo, en la fuente y en el JNI; el límite en `/upload` y en `/precheck`, la devolución del cupo, que una sesión anterior no devuelva el de la actual y el reinicio al cambiar de sesión) y en todas falló una prueba. La primera versión de H15 fallaba en 29 de 96 ejecuciones en paralelo: abría una sesión mientras la cola aún soltaba el envío, y la cola lo rechaza por diseño. La prueba ahora espera; después, 192 ejecuciones de la suite del servidor, 8 en paralelo, sin fallos.

## Límites

- Estos límites eran los de antes de la ejecución. La cancelación del render sigue probada solo en host, no en el Moto.
- **El límite es por sesión, no de hojas:** **Detener sesión** e **Iniciar sesión**, o reiniciar la app, permiten otro trabajo.
- **Detener la sesión no detiene una transferencia en curso.** La única parada es apagar la L120.
- El tiempo de espera de 60 s es por llamada; no hay límite total.
- `e5b/android/tools/compile.sh` y `e5c/android/tools/compile.sh` no se volvieron a ejecutar; los dos builds compilan las mismas fuentes.
- No hay servicio en primer plano: si se cambia de aplicación, Android puede terminar el proceso a mitad del envío.
- `COMPLETED` significa que USB aceptó todos los bytes, no que haya papel impreso ni color correcto. No garantiza ejecución exactamente una vez: bases nuevas permiten otra impresión.

## Procedimiento (autorizado y ejecutado el 2026-12-18)

El texto es el previo a la ejecución; lo ocurrido está en la sección siguiente. Dos previsiones no se cumplieron: el envío duró unos 75 s (no unos 5 min) y la orientación EXIF fue 1 (no 6).

1. **Build definitivo** con la clave local de pruebas (`print/tools/build.sh`). Anotar tamaño y SHA-256 del APK y la huella del certificado, fuera de Git.
2. **Preflight ADB de solo lectura:** `adb devices -l`; `getprop ro.build.version.sdk` (24) y `ro.product.cpu.abi`; `am get-current-user`; `pm list packages org.motoprint` (`org.motoprint.e5c.print` no debe estar); `pm list packages -d` (Print Bridge desactivada); `dumpsys usb` (L120 `04b8:005e` presente, sin copiar su número de serie); `dumpsys print` sin trabajos activos; `pidof org.motoprint.e5c.dryrun` y `pidof org.motoprint.e2p4.print` sin salida; `dumpsys battery` (con OTG no carga; empezar con al menos un 50 %); `df /data`.
3. **Durante toda la prueba** no abrir `org.motoprint.e2p4.print` ni las apps de ensayo.
4. **Preparación física:** **una** hoja carta en la bandeja, niveles de tinta revisados a ojo, L120 encendida y sin errores, sin trabajos de otros equipos.
5. **Logcat** capturando desde antes de abrir la app.
6. **Instalación:** verificar el SHA-256 local, `adb install <apk>` (sin `-r`) y comparar `adb exec-out cat <ruta de pm path> | sha256sum`. Si difiere, detenerse.
7. **Sesión:** abrir la app, comprobar el encabezado de impresión real, **Iniciar sesión**, conceder el permiso USB sin marcar «predeterminado», **Emparejar** y escribir el código en el navegador del celular (una cookie del ensayo ya no sirve).
8. **Subir UNA sola foto VERTICAL de cámara** (para probar la orientación EXIF 6). **No subir una segunda** ni iniciar otra sesión: sin papel acabaría en `UNCERTAIN`. La app la rechaza en esta sesión; si el primer render falla (`FAILED`), el cupo vuelve: detenerse y revisar antes de subir nada. No salir de la app, no apagar la pantalla y no pulsar **Detener sesión** hasta el resultado.
9. **Esperado:** `RENDERING` → `QUEUED` → `COMPLETED`. El render tarda del orden de 25 s y el envío puede tardar **varios minutos** (unos 5, extrapolando de E2-P4-D). En el registro: `RENDERED … orientation=6`, `RUN … status=COMPLETED opens=1`, `accepted` igual a `prn_bytes`; en `execution_results`, `cleanup_result=OK`. Si `orientation` no es 6, la impresión sigue siendo válida pero la orientación 6 queda sin probar: no subir otra.
10. **Papel, confirmado por el usuario:** foto completa, derecha (no girada), centrada y con colores plausibles; revisar el **margen superior** (Gutenprint declara 0 pt y la foto ocupa todo el alto).
11. **Si es `UNCERTAIN`** (o queda `RESERVED`/`STARTED` tras cerrarse la app): **no reintentar**. Revisar la impresora y conservar el papel **antes** de pulsar **Revisar**.
12. **Parada de emergencia:** apagar la L120.
13. **Al terminar:** **Detener sesión** y desconectar la L120.
14. **Evidencias,** fuera de Git y con permisos restringidos: hashes; preflight; `databases/` (`e5b-queue.db`, `e5b-custody.db`, `e5d-events.db` y sus journals) con `adb exec-out run-as org.motoprint.e5c.print cat databases/<archivo>`; logcat; capturas de los dos teléfonos; **foto del papel**, privada. No desinstalar ni borrar datos.

**Criterios de PASS,** todos:

- Técnico: `COMPLETED`, `accepted` = longitud del PRN, `opens=1`, `cleanup=OK`, un único trabajo en la cola, sin cierres de la app.
- Papel, según el usuario: foto completa, derecha, centrada y con colores plausibles. El margen superior se anota.

## Ejecución en dispositivo (2026-12-18)

**Resultado: PASS.** Una sola impresión real, enviada desde un celular por la LAN a la L120. Datos aportados por el usuario, que hizo la ejecución.

### APK e instalación

- APK `org.motoprint.e5c.print`: 2.368.184 bytes, SHA-256 `890d3389c8636e4b169a949801c899ff90662a82a83da3144698c1f6811743d7`.
- Certificado de prueba local `<HUELLA_CERTIFICADO_LOCAL>` (no es de distribución). `libmotoprint.so` `e3e89716…`.
- Instalado solo para el usuario 0, con el hash verificado.
- Preflight: batería al 88 %, Print Bridge desactivada, L120 presente, permisos USB reiniciados tras reconectarla. Una primera comprobación previa se detuvo con la batería al 3 %: decisión correcta, no se instaló.

### Recorrido

- Emparejamiento por código y una foto de cámara vertical de 3000×4000 (JPEG de 3,07 MB). **`orientation=1`**: la cámara guardó los píxeles ya en vertical.
- Decodificación 2806 ms, render 27.049 ms, PRN de 19.499.273 bytes, RSS pico 98 MB.
- `COMPLETED`, `opens=1`, `writes=1191`, `accepted=19.499.273` (= longitud del PRN), limpieza OK, error nulo. De `QUEUED` a `COMPLETED`: 74,7 s.

### Papel

`PAPER_CONFIRMED_BY_HUMAN`, solo en este informe: foto completa, derecha y centrada. Márgenes de unos 3 mm abajo y a los lados, **sin margen arriba**. Franjas blancas muy finas, visibles con esfuerzo. La impresión tardó entre 30 y 60 s, sin ruidos anómalos.

### Hallazgos

- **(a) Margen superior 0** (Gutenprint declara 0 pt): posible riesgo de tinta en el rodillo. Se propone un margen superior mínimo de 3 mm.
- **(b) Franjas finas:** pendiente una comprobación de inyectores para distinguir obstrucción de efecto del modo de impresión.
- **(c) EXIF 6 no ejercitado en el dispositivo:** la rama de orientación con banda de rotación solo está probada en host.

### Evidencia privada

Fuera de Git: bases de datos (SHA-256 `queue` `33a43f7682dd08294909104cadaed0874d69cd9fa1bce8d2148403322172c480`, `events` `5ca8f58e42cad6a133ee3896b7a0262f98fce96f6f3e14ebf019072195639b95`, `custody` `76bf0ebf8a75ba9ac9912d5d2480abb984c00ba707027df49a09e96ac7b2c46b`), capturas, logcat y foto del papel. La foto contiene datos de terceros tapados y no se publica.

### Nota posterior

El usuario hizo después un mantenimiento de inyectores. Según su observación, las franjas blancas finas (hallazgo b) ya no son perceptibles; se confirmará en la próxima impresión. El margen superior (hallazgo a) se aborda en [E5-E](E5-E-RESULTADOS.md).

### Límites

- Una sola impresión; la calidad no se comparó con una referencia.
- Sin servicio en primer plano.
- Token en claro en la LAN (riesgo aceptado).
- `COMPLETED` y el papel confirmado por una persona son cosas distintas: aquí coinciden, y solo en esta ejecución.
