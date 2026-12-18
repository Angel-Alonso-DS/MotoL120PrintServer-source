# E5-E: margen superior mínimo en el render

2026-12-18, rama `e5e-margin` desde `f0e43f6` (main). Sin ADB, teléfono, impresora ni clave privada. Las secciones previas son de host. El cambio se imprimió el 2026-12-18: véase [Ejecución en dispositivo](#ejecución-en-dispositivo-2026-12-18).

## Motivo

En [E5-D](E5-D-RESULTADOS.md) la foto salió sin margen superior: Gutenprint declara 0 pt arriba para la L120 y el núcleo coloca la imagen donde empieza el área imprimible declarada. Imprimir hasta el borde puede manchar de tinta el rodillo. Los demás bordes tenían unos 3 mm.

## Cambio

- [`render_core`](../e5a/native/render_core.c): `render_options` recibe `top_margin_pt` y `top_margin_set`. Sin `top_margin_set` rige `RENDER_DEFAULT_TOP_MARGIN_PT` = **8,5 pt** (unos 3 mm). Con él, el valor es el dado: **0 reproduce el comportamiento anterior**; un valor negativo, NaN o mayor que la mitad de la página (396 pt en Letter) se rechaza con `RENDER_E_ARGUMENT`, sin salida.
- El área de encaje empieza en `max(techo(superior declarado), techo(margen))`. Se redondea hacia arriba, como el resto del área: 8,5 pt quedan en **9 pt** (3,2 mm). Si el controlador declarase más margen, manda el del controlador. Izquierda, derecha e inferior no cambian.
- La imagen se ajusta sin deformarse y centrada en el área resultante; la altura útil baja 9 pt.
- [`img2prn`](../e5a/tools/img2prn.c) acepta `--top-margin PT`; [`measure.sh`](../e5a/tools/measure.sh) acepta `MEASURE_ARGS` para repetir la matriz con `--top-margin 0`.
- La app de impresión y el JNI usan el valor por defecto, sin configuración propia. Los inicializadores de `render_options` de las pruebas y del JNI llevan los dos campos nuevos a cero.

Efecto sobre la colocación (puntos; Letter 612×792; área declarada 594×783 desde arriba 0):

| imagen | antes: tamaño y posición | ahora: tamaño y posición |
|---|---|---|
| foto vertical 3000×4000 | 587×783 en (12, 0) | 580×774 en (16, 9) |
| foto horizontal 4000×3000 (girada) | 587×783 en (12, 0) | 580×774 en (16, 9) |
| 2376×3132, casi la proporción de la hoja | 594×783 en (9, 0) | 587×774 en (12, 9) |

La foto mide un 1,2 % menos por lado y deja de tocar el borde superior; los márgenes laterales crecen unos 4 pt. La parte inferior no cambia: el área termina donde terminaba.

## Matriz de E5-A repetida

La matriz de 18 casos se repitió con el margen por defecto y con `MEASURE_ARGS='--top-margin 0'`:

- Con margen 0, **los 18 tamaños y SHA-256 coinciden con [los de E5-A](../e5a/E5-A-RESULTADOS.md)**: el código nuevo no cambia nada más.
- Con el margen por defecto, **los 18 PRN cambian de tamaño y de hash**, todos más pequeños (de un 1,8 % a un 2,4 %), porque la imagen mide 9 pt menos de alto. La causa es solo el margen. Cada caso dos veces, idéntico entre ejecuciones y `parse-escp2` con código 0 y sin stderr.
- Para el perfil de E5-D (3000×4000, `Standard`/`Photo` 720×360) el PRN de 19.499.273 bytes bajará en torno a un 2 %.

Tiempos y memoria se midieron de nuevo, pero son del host y no se comparan aquí. Tamaños y SHA-256 nuevos (los de E5-A, en su informe):

| imagen | Quality | ImageType | dpi | bytes E5-A | bytes con margen | SHA-256 con margen |
|---|---|---|---|---:|---:|---|
| camera | Economy | Photo | 360x180 | 1.681.676 | 1.647.276 | `93c8664250cb7cfce6f93577c3cd65c34f8938e11d9e2514075163b16ac4c943` |
| camera | Standard | Photo | 720x360 | 14.579.833 | 14.246.751 | `e5fdca3c26b753962cfa9efb347c852be1cfe255d9958ac01cb7aa7fc615dcc6` |
| camera | High | Photo | 720x720 | 29.020.648 | 28.500.913 | `81effff494897df257376c05dd986187f784c6f7ecd93ecc04f95efccbced156` |
| camera | Photo | Photo | 1440x720 | 57.059.560 | 55.757.327 | `728636688f0947b5b44def2baf68f3e9cbb5925bcb8a7e53b8fd3d558ecf4942` |
| portrait | Economy | Photo | 360x180 | 1.686.379 | 1.653.510 | `148403af3d2af81ae35989cb1b89fa6b740af8711b6270c4aec4a7b3a4d8a283` |
| portrait | Standard | Photo | 720x360 | 14.594.717 | 14.269.835 | `752f38ae89e9535ddbd070758d5b724c940bbeac8d3bcb38696e20feebca9441` |
| portrait | High | Photo | 720x720 | 29.208.679 | 28.541.412 | `fa6f2616cf44ae6cb418540c8969338cf50d9cfe29c1af56ac0d4240fc232de0` |
| portrait | Photo | Photo | 1440x720 | 57.333.648 | 56.045.335 | `2f75d24d6083dd62a6e03caa4c58c0c72452d2944c28c7c2d72254782bd57ff4` |
| small | Economy | Photo | 360x180 | 1.563.757 | 1.535.256 | `0e207bae128ce879c581dd777562dfa684eb327dc62037d757d5ee8fc74a1ccd` |
| small | Standard | Photo | 720x360 | 14.294.778 | 13.985.033 | `30ed118dc8ddca9311c7ee3d5dadbcea99c3bcae60a7adafaa9db4dfd1f4f851` |
| small | High | Photo | 720x720 | 28.487.609 | 27.850.720 | `67ea73f58db6e704b26cfbf92eac049ddd10005ee7b7ec8e8993f89cd97526d9` |
| small | Photo | Photo | 1440x720 | 55.879.702 | 54.646.354 | `8e35c131e2ae6fb4d28ab6212c9b359bd949a17ee68adc3662502b132f139cba` |
| noise-letter | Economy | Photo | 360x180 | 4.006.149 | 3.916.223 | `581e07f97ea8ef59b3b9887c03476462cb0881fa6b6d32aab9fb849ed2ac1194` |
| noise-letter | Standard | Photo | 720x360 | 19.810.993 | 19.348.711 | `85fd6214b64a1a3ea2f727f4b1d18ce9669c35acdede99fce19ebe7c00ffe2e5` |
| noise-letter | High | Photo | 720x720 | 39.652.291 | 38.733.100 | `806e10cc5b2e3138857870cdad6abc093dd36dfc66e2ff2e9e735da636051724` |
| noise-letter | Photo | Photo | 1440x720 | 78.886.391 | 77.058.791 | `23266e3619402f70f7858f4476ec2fa7ded99802c15175b2012301003c823b80` |
| camera | Draft | Photo | 360x360 | 4.100.691 | 4.002.666 | `400a3fb9219b1a159d6aa881d9569cdb84a9c3b20dc0b10708f079782c6a6798` |
| camera | Standard | TextGraphics | 720x360 | 14.628.704 | 14.293.512 | `da0584af3a9d5223e2113c8e24088e7c5d4095b33bcfd05c5764218e36945a1a` |

## Identidad de la app de impresión

Para distinguirla en el teléfono de la de E5-D, que comparte paquete: `versionCode` 2 (E5-D: 1), `versionName` `0.2-e5e`, etiqueta «E5-E Impresión LAN» y encabezado fijo «E5-E IMPRESIÓN REAL POR LAN — MARGEN SUPERIOR 3 MM — 1 HOJA CARTA — PARADA: APAGAR LA L120». El paquete sigue siendo `org.motoprint.e5c.print`, y con él sus bases. `build-apk.sh` comprueba en el APK (con `aapt2 dump badging`) paquete, `versionCode`, `versionName` y etiqueta, y G04 de `print/tools/test.sh` comprueba que manifiesto, pantalla y script coinciden. La app de ensayo no cambia (1, `0.1`).

## Compilación cruzada

`libmotoprint.so` nueva: 1.505.332 bytes, SHA-256 `8f4efe326f7364b7fafdbbca6fae139737ad3c72326c230cd8a84dd7daf88220` (la de E5-D era `e3e89716…`). La misma auditoría: ARMv7, dependencias `libm`, `libdl`, `libc`, 74 importaciones sin faltantes ni prohibidas y dos exportaciones. Los XML no cambian (`xml.zip` `b3191e88…`, manifiesto `4e9bb905…`). El binario se guarda fuera del repositorio y [`build-apk.sh`](../e5c/app/tools/build-apk.sh) ahora fija este hash.

## Pruebas host

Sin las líneas de aviso de la JVM y de SLF4J. T09 comprueba, con el perfil de la L120: la imagen empieza a 9 pt (≥ 8,5) del borde superior en cuatro formas de imagen, un 8,5 explícito da el mismo PRN que el valor por defecto, el 0 da el área anterior (superior 0) y un PRN distinto, solo se mueve el borde superior (izquierda, anchura y borde inferior iguales), proporciones y centrado conservados, un margen de 100 pt se respeta, 0 y 396 se aceptan y −0,001, −1, 396,001, 792, 10⁹, NaN y ±∞ se rechazan sin salida; con `top_margin_set` a 0 el valor no se lee.

`experiments/e5a/tools/test.sh`, exit 0:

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
T09 top margin: 8.5 pt by default, 0 as before, only the top moves, out-of-range values refused PASS
T08 30 renders, ending well or badly, under LeakSanitizer PASS
render_core: 10 cases PASS
--- plain build
T00 nothing renders before render_init PASS
T01 zero, negative and huge dimensions and missing arguments are refused without output PASS
T02 unknown, fixed or unoffered settings are refused without output PASS
T03 a source failing at the start, halfway or at the end aborts, and the core stays usable PASS
T04 write errors and the output limit are reported PASS
T05 two renders of the same input are identical PASS
T06 a landscape image equals its clockwise rotation, whatever the band size PASS
T07 fit: inside the imageable area, proportions kept, centred, rotated when landscape PASS
T09 top margin: 8.5 pt by default, 0 as before, only the top moves, out-of-range values refused PASS
heap in use after 5 rounds: 8131920 bytes; growth over 40 more rounds (120 renders): 0 bytes
T08 heap does not grow across repeated renders PASS
render_core: 10 cases PASS
--- img2prn and to-ppm.sh
ok bytes=1498732 source=90x120 dpi=360x360 rotated=0 passes=1 image_pt=580x774 at 16,9 area_pt=594x774
img2prn: deterministic; existing, truncated, non-PPM, empty and bad-option inputs refused PASS
list-options: driver=escp2-l120 PageSize=Letter parameters=338
E5-A host tests PASS
```

`experiments/e5b/tools/test.sh`, exit 0:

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

`experiments/e5c/tools/test.sh`, exit 0:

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
N06 JNI cancel in the middle of a render: full=3206ms, stopped 2ms after the flag, no file PASS
N04 the JNI output is byte-identical to img2prn with the same profile PASS
E5-C1 host tests PASS
```

`experiments/e5c/dryrun/tools/test.sh`, exit 0:

```
dry-run queue: line 97 replaced, 99 other lines unchanged
dry-run output identical to the reference SHA-256 PASS
USB host identical to the E2-P4 original except the transfer line; self-test rejects other differences
transformer refuses zero, two or commented calls and source-tree output PASS
audit self-test: forbidden, missing and unexpected native entries are detected
E5-C2 dry-run host checks PASS
```

`experiments/e5c/print/tools/test.sh`, exit 0:

```
print queue: line 50 replaced, 99 other lines unchanged
G01 print mode keeps the only bulkTransfer call and sets the 60 s write timeout PASS
USB host identical to the E2-P4 original, no line excepted; self-test rejects any difference
dry-run queue: line 97 replaced, 99 other lines unchanged
G: print and dry-run queues differ only in the transfer line and the write timeout
G02 print mode refuses zero, two or commented calls, a missing composition and unknown modes PASS
G03 one job per session in the print app, no limit in the rehearsal PASS
G04 print manifest, header and audit agree: versionCode 2, 0.2-e5e, E5-E Impresión LAN PASS
audit self-test: forbidden, missing and unexpected native entries are detected
E5-E print host checks PASS
```

`experiments/e5c/print/tools/build.sh` con keystore temporal (PKCS12, contraseña aleatoria; también se repitió el de ensayo, que pasó), borrado junto con el APK (android-36.1, build-tools 37.0.0, Kotlin 2.3.21, OpenJDK 25.0.4+7, NDK r30). Se omiten el aviso de `newInstance` obsoleta y los de la JVM. El hash es de un build temporal y no sirve para instalar:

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
lib/armeabi-v7a/libmotoprint.so sha256=8f4efe326f7364b7fafdbbca6fae139737ad3c72326c230cd8a84dd7daf88220
APK audit PASS
package: name='org.motoprint.e5c.print' versionCode='2' versionName='0.2-e5e' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
application: label='E5-E Impresión LAN' icon=''
APK bytes=2368182 sha256=099f88f612ed9243d42d224eb926166838621e0d9a4f6bd832834ea83ade787b
E5-E print build PASS
```

Controles sobre copias temporales, no versionados: cinco mutantes de `render_core.c` (margen ignorado, margen por defecto 0, sin límite de media página, margen también abajo y valores negativos aceptados) y en todos falló T09. Un primer mutante no compilaba y se rehízo.

## Límites

- Estos límites eran los de antes de la ejecución; lo ocurrido en el teléfono está en la sección siguiente.
- No se tocó el resto del procedimiento de E5-D: sin servicio en primer plano, un trabajo por sesión.

## Procedimiento (autorizado y ejecutado el 2026-12-18)

El texto es el previo a la ejecución, con otro APK y otros criterios que el de E5-D. Lo ocurrido, en la sección siguiente; la condición de franjas del punto 10 quedó sin concluir.

1. **Build definitivo** (`versionCode` 2, `0.2-e5e`) de `print/tools/build.sh` con `NATIVE_LIB` y `GUTENPRINT_ASSETS` de `toolchain/e5e` y la clave local de pruebas. Debe firmarse con la **misma clave** que el de E5-D, o `-r` fallará. Anotar tamaño y SHA-256 del APK y la huella del certificado, fuera de Git.
2. **Preflight ADB de solo lectura:** `adb devices -l`; `getprop ro.build.version.sdk` y `ro.product.cpu.abi`; `am get-current-user`; `pm list packages org.motoprint` (`org.motoprint.e5c.print` de E5-D debe seguir instalado, con `versionCode` 1: `dumpsys package org.motoprint.e5c.print`) y `pm list packages -d` (Print Bridge desactivada); `dumpsys usb` (L120 `04b8:005e` presente, sin copiar su serie); `dumpsys print` sin trabajos activos; sin procesos de `org.motoprint.e2p4.print` ni de las apps de ensayo; **batería de al menos el 50 %** (en E5-D una comprobación se detuvo al 3 %); `df /data`.
3. No abrir `org.motoprint.e2p4.print` ni las apps de ensayo durante la prueba.
4. **Preparación física:** **una** hoja carta, tinta revisada, L120 encendida y sin errores. Revisar a ojo la hoja y el rodillo antes de empezar.
5. **Logcat** capturando desde antes de abrir la app.
6. **Instalación sobre la app de E5-D,** con el hash del APK verificado antes y después de copiarlo: `adb push` del APK a un directorio temporal del teléfono, **`pm install -r --user 0`** desde ahí y borrar la copia después. Se conservan sus datos y bases (`e5b-queue.db`, `e5b-custody.db`, `e5d-events.db`) con el trabajo `COMPLETED` de E5-D. El límite de un trabajo es **por sesión**: tras el reinicio de la app, la sesión nueva admite uno. Comprobar después `versionCode=2` y `versionName=0.2-e5e` con `dumpsys package` y que el encabezado de la pantalla es el de E5-E. Si `-r` falla por firma, detenerse: no se desinstala sin indicación del usuario, para no perder evidencia. Reiniciar los permisos USB tras reconectar la L120.
7. **Sesión:** abrir la app, comprobar el encabezado «E5-E … MARGEN SUPERIOR 3 MM», **Iniciar sesión**, conceder el permiso USB sin marcar «predeterminado», **Emparejar** y escribir el código en el navegador del celular.
8. **Subir UNA sola foto VERTICAL de cámara.** Ninguna segunda, ni otra sesión: sin papel acabaría en `UNCERTAIN`. No salir de la app ni pulsar **Detener sesión** hasta el resultado.
9. **Esperado:** `RENDERING` → `QUEUED` → `COMPLETED`; `accepted` igual a la longitud del PRN, **menor que los 19.499.273 bytes de E5-D en torno a un 2 %** si la foto es de 3000×4000; `opens=1`; limpieza OK; un único trabajo. El envío tardó unos 75 s en E5-D.
10. **Papel, confirmado por el usuario:**
    - **margen superior visible, de unos 3 mm**, medido con regla y comparado con los de los lados;
    - foto completa, derecha, centrada y con colores plausibles;
    - **ausencia de franjas perceptibles** (confirmación de lo observado tras el mantenimiento de inyectores);
    - rodillo sin tinta fuera de la hoja.
11. **Si es `UNCERTAIN`:** no reintentar; revisar la impresora y conservar el papel antes de **Revisar**.
12. **Parada de emergencia:** apagar la L120.
13. **Al terminar:** **Detener sesión** y desconectar la L120.
14. **Evidencias,** fuera de Git: hashes, preflight, bases, logcat, capturas de los dos teléfonos y foto del papel, privada. Sin IP, nombres de archivo ni huellas en los informes.

**Criterios de PASS,** todos: los técnicos del punto 9 y los de papel del punto 10. Un margen superior ausente o de menos de 2 mm, o franjas perceptibles, no es PASS.

## Ejecución en dispositivo (2026-12-18)

**Resultado: PASS en lo que se probó: el margen superior.** Una sola impresión real. Datos aportados por el usuario, que hizo la ejecución. Las franjas no son concluyentes y EXIF 6 sigue sin ejercitarse.

### APK e instalación

- APK `org.motoprint.e5c.print` v0.2-e5e (`versionCode` 2): 2.368.184 bytes, SHA-256 `62b7822e06ccde77cb5629d2b5c00f08b24406fae8af2224d07d091ca11e8edd`.
- Certificado de prueba local `<HUELLA_CERTIFICADO_LOCAL>`, **la misma clave que E5-D**. `libmotoprint.so` `8f4efe32…`.
- Instalado con `pm install -r --user 0` sobre la v1 de E5-D. El logcat muestra «Retaining data»: **las bases de E5-D se conservaron**, y la sesión que E5-D dejó abierta quedó `CLOSED` al iniciar la nueva. Es lo que el procedimiento no podía asegurar desde el equipo de desarrollo.

### Recorrido

- Foto de cámara vertical de 3000×4000 (JPEG de 2,05 MB), **`orientation=1`**. Decodificación 2659 ms, render 25.173 ms, PRN de **16.083.301 bytes**, RSS 97,5 MB. Batería al 79 %.
- `COMPLETED`, `opens=1`, `writes=982`, `accepted=16.083.301` (= longitud del PRN), limpieza OK. De `QUEUED` a `COMPLETED`: 73,3 s.
- El PRN es un 17,5 % menor que el de E5-D (19.499.273 bytes), más de lo que predecía el margen (un 2 %). La foto y su JPEG son otros, y con ellos cambia el contenido de las pasadas; no se atribuye a ninguna causa.

### Papel

Confirmado por el usuario: **margen superior de unos 3 mm, como los laterales**; foto completa, derecha y centrada; sin anomalías.

### Resultado por criterio

- **Margen superior visible de unos 3 mm: cumplido.** El hallazgo (a) de E5-D queda **RESUELTO**.
- **Franjas: NO CONCLUYENTE.** Se ven, pero la imagen de origen ya las contenía (era una foto de una hoja impresa), así que no distinguen un fallo de impresión de la imagen. Pendiente: imprimir una foto con zonas de color liso. La observación de que desaparecieron tras el mantenimiento de inyectores no queda confirmada ni desmentida.
- **EXIF 6:** sigue sin ejercitarse en el dispositivo (`orientation=1`).
- Rodillo sin tinta fuera de la hoja: no consta en lo aportado.

### Evidencia privada

Fuera de Git: bases de datos (SHA-256 `queue` `d195f55b18dcae750ae7b0a633396f8e095312c37e6aacd2538d089555cae1af`, `events` `6d3999b20dd244fe6fdc949d5a8cffe4b913c10aa818f5ab2c326c0807bcd118`, `custody` `87f7287dee65b9dc5cf279c33dd5d4e433fa2f0e587f04f6e24e9d83b1cbf32c`) y la foto del papel, que no se publica.

### Límites

- Una sola impresión; la calidad no se comparó con una referencia.
- Sin servicio en primer plano. Un trabajo por sesión.
- Pendientes: franjas con una imagen de color liso, EXIF 6 en el dispositivo y servicio en primer plano.
