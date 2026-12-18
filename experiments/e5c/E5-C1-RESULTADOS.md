# E5-C1: servidor HTTP, emparejamiento, subida→render→cola y biblioteca ARMv7

2026-12-13, rama `e5c1-server` desde `e5b-queue` (`b7e509c`). Sin teléfono, ADB ni impresora. **Nada se ha ejecutado en Android ni en ARM.** El usuario compiló los componentes Android con `compile.sh`; tras corregir tres avisos de nulabilidad, la compilación terminó en PASS (ver abajo).

## Diseño

- [`LanServer`](server/src/org/motoprint/e5c/LanServer.kt): HTTP/1.1 sin dependencias ni TLS, puerto **8620** en todas las interfaces solo entre `openSession()` y `closeSession()`. `GET /`, `POST /pair`, `POST /upload`, `GET /status?job=…`. Un único hilo de render; el PRN se entrega a `LanQueueAuthority`. **No envía la cola:** `runNext()` queda para el llamador (E5-C2).
- Solo se acepta `Host` igual a la IPv4 y puerto del teléfono (no nombres ni IPv6). En los `POST`, `Origin` es obligatorio e igual a ese host, y `X-MotoPrint: 1`. `GET /status` exige la cookie y `X-MotoPrint: 1`; `Origin` es opcional (los navegadores suelen omitirlo en un `GET` a la misma web), pero si llega debe coincidir.
- [`PairingCode`](server/src/org/motoprint/e5c/Pairing.kt): 8 dígitos solo tras `startPairing()`, 2 minutos, un uso, 5 fallos. Al acertar, `queue.pair` y cookie `mp_token` (`HttpOnly; SameSite=Strict; Path=/`, un año).
- `/upload` comprueba cabeceras, cookie, sesión, cola, plazas (incluidos los renders pendientes) y longitud antes de leer el cuerpo. Después: archivo temporal, firma JPEG/PNG, `202`.
- `/status`: `RENDERING`, `FAILED` (con motivo), `VOID`, o el estado de la cola. Un trabajo ajeno responde igual que uno inexistente.
- `LanQueueAuthority` (único cambio en E5-B, con la prueba Q13): `precheck(origen, token)`, sin efectos, y `authenticationFailed(origen)`, para que las cookies malas cuenten para el bloqueo por origen.
- Núcleo de E5-A: `render_oriented(…, orientación, …)` compone la orientación EXIF con el giro a apaisado en una sola transformación; `render()` es orientación 1. La matriz de E5-A repetida da los mismos 18 SHA-256.
- [`rgb_source`](native/rgb_source.c): filas con `pread` sobre el RGB. [JNI](native/e5c_jni.c): perfil fijo `Standard`/`Photo`/`Plain`/`Color`, no sobrescribe la salida y la borra si falla.
- [`AndroidRenderer`](android/src/org/motoprint/e5candroid/AndroidRenderer.kt): `BitmapRegionDecoder` por franjas de 8 MiB a RGB temporal, máximo 50 MP, transparencia sobre blanco, `ExifInterface`. [`AndroidLanServer`](android/src/org/motoprint/e5candroid/AndroidLanServer.kt) extrae y verifica los XML y conecta las piezas; no hay Activity ni servicio.

## Avisos de nulabilidad

`android.jar` anota como nulables valores que el JDK del host no anota, así que las pruebas host no los muestran.

- `LanServer`: la IP del cliente (`socket.inetAddress?.hostAddress`, usada para el bloqueo por origen; no es la cabecera `Origin`) es `String?`. Ahora, si falta, la petición se rechaza con 400 sin leer el cuerpo.
- `AndroidRenderer`: el resultado de `BitmapRegionDecoder.newInstance` se declara `BitmapRegionDecoder?`. La anotación del SDK solo produce un aviso y el tipo inferido no garantiza la nulabilidad; con el tipo explícito, un `null` en Android 7 llega a la comprobación y lanza el `RenderException` previsto en vez de una excepción por nulo. El `try/catch` se conserva.

## Límites

| Cosa | Valor |
|---|---|
| Línea de petición y cabeceras | 8 KiB, 10 s en total |
| Cuerpo de imagen | 20 MiB, 30 s de inactividad |
| Conexiones | 2 simultáneas, sin keep-alive |
| PRN | 32 MiB |
| Imagen | 50 MP en Android (el núcleo admite 64 MP) |
| Historial de `/status` | 100 trabajos, en memoria |

## Pruebas

`tools/test.sh` (variables de E5-B más `GP_WORK` de E5-A). Salida literal, salvo la ruta del `.jar`:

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
LanServer: 10 cases PASS
--- native
N01 the RGB file source is re-readable in any order and refuses what does not match PASS
N02 the eight EXIF orientations print as their reference rotations, whatever the band size PASS
N03 the output limit holds in every orientation; unknown orientations are refused PASS
WARNING: A restricted method in java.lang.System has been called
WARNING: java.lang.System::load has been called by org.motoprint.e5c.JniCheckKt in an unnamed module (file:<jni.jar>)
WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module
WARNING: Restricted methods will be blocked in a future release unless native access is enabled

N04 JNI on the host: renders, never overwrites and leaves no output on failure PASS
N04 the JNI output is byte-identical to img2prn with the same profile PASS
E5-C1 host tests PASS
```

N04 es adicional: compila el mismo JNI para el host y compara su PRN con el de `img2prn`.

También repetidas y en PASS: `e5a/tools/test.sh`, la matriz `measure.sh` de E5-A y `e5b/tools/test.sh` (18 casos, con Q13).

H09 y H10 cubren `Origin` en `GET` y `POST`.

Controles (copias temporales, no versionados, anteriores a H09 y H10): ocho protecciones desactivadas una a una (cabecera propia, `Origin`, reservas, fallos de emparejamiento, propietario en `/status`, plazo total de cabeceras, renders de una sesión anterior, composición de orientaciones) y en todas falló una prueba. La suite del servidor pasó 96 ejecuciones, 8 en paralelo, tras corregir un defecto que la sobrecarga destapó: `closeSession` volvía con el puerto todavía aceptando.

## Cross-build ARMv7/API 24

```sh
E5C_WORK=<nuevo> ANDROID_NDK=<r30> GUTENPRINT_TARBALL=<5.3.5.tar.xz> GUTENPRINT_XML=<GP_WORK>/stage/share/gutenprint/5.3/xml \
NIX_LD=<ld.so> NIX_LD_LIBRARY_PATH=<libstdc++ y zlib del host> bash experiments/e5c/native/tools/cross-build.sh
```

```
inputs: NDK 30.0.16248370, gutenprint-5.3.5.tar.xz SHA-256 verified
libgutenprint.a: 2170300 bytes
assets: xml_files=326 manifest_sha256=4e9bb905c43a95605e6ab0444e423356382ade11bda02ec72ed2c9f79a50d339
audit: ELF32 ARM; NEEDED=libm.so,libdl.so,libc.so; strong_imports=74 missing=0 forbidden=0; exports=Java_org_motoprint_e5c_NativeRender_nativeInit,Java_org_motoprint_e5c_NativeRender_nativeRender
libmotoprint.so: 1504308 bytes, SHA-256 373f5734a7f101fb583e107c814f92c3f13f94eb4381e5c1969114f0b3bafa2c
xml.zip: 1047011 bytes
E5-C1 cross-build armeabi-v7a/API24 PASS
```

Sigue [E1-A](../../docs/research/E1A-RESULTS.md), con `--disable-shared --with-pic` para enlazar Gutenprint dentro de la única `.so`. El NDK de E1-A había desaparecido de `/tmp`: se descargó otra vez el mismo ZIP a un directorio temporal y coincidieron el SHA-1 oficial y el SHA-256 registrados. El binario y los assets no se versionan.

## Compilación Android

```sh
BUILD_DIR=<nuevo> KOTLIN_HOME=<kotlin> JAVA_HOME=<jdk> ANDROID_JAR=<android.jar> ANDROID_BUILD_TOOLS=<build-tools> \
NATIVE_LIB=<libmotoprint.so> ANDROID_NDK=<r30> NIX_LD=<ld.so> NIX_LD_LIBRARY_PATH=<…> \
  bash experiments/e5c/android/tools/compile.sh
```

La comprobación de identidad del host USB sigue en `e5b/android/tools/compile.sh`.

El usuario la ejecutó tras las correcciones con android-36.1, build-tools 37.0.0, Kotlin 2.3.21, OpenJDK 25.0.4+7 y NDK r30. Salida literal:

```
audit: ELF32 ARM; NEEDED=libm.so,libdl.so,libc.so; strong_imports=74 missing=0 forbidden=0; exports=Java_org_motoprint_e5c_NativeRender_nativeInit,Java_org_motoprint_e5c_NativeRender_nativeRender
E5-C1 component compile, separation, dex min-api 24 and native audit PASS
```

Único aviso restante: `BitmapRegionDecoder.newInstance(String, Boolean)` está obsoleta desde API 31, sin efecto en API 24.

`libmotoprint.so`: SHA-256 `373f5734a7f101fb583e107c814f92c3f13f94eb4381e5c1969114f0b3bafa2c`. El binario se guarda fuera del repositorio.

Límite: stubs del SDK 36.1 con `--min-api 24` y una `.so` auditada, **nunca ejecutada en ARM ni en Android 7**.

## Riesgos

- Un navegador puede mostrar error de red en vez del estado cuando se rechaza una subida sin leer el cuerpo y aún está enviando. No probado con navegadores reales; la página tampoco se ha probado en ninguno.
- Cualquier equipo de la LAN puede ocupar las dos conexiones (el cuerpo no tiene plazo total) o anular un código con 5 intentos.
- Sin TLS: quien escuche la red ve el código y la cookie (aceptado).
- El bloqueo es por IP: un navegador con cookie revocada que siga consultando bloquea esa IP hasta otra sesión.
- `closeSession()` no cierra la sesión de la cola (E5-B no tiene esa operación): lo ya encolado se enviará si se llama a `runNext()`, hasta que otra sesión lo anule.
- Renders pendientes y estados se pierden si el proceso muere.
- Moto: RGB temporal de hasta 150 MB; decodificar por franjas cuesta más en JPEG grandes y con PNG puede no ahorrar memoria; `stp_malloc` aborta el proceso sin memoria; el PRN se copia al heap al enviar. Tiempos y memoria no medidos.
- Gutenprint no promedia al reducir (aliasing posible, no evaluado).

## Licencias

`libmotoprint.so` enlaza estáticamente Gutenprint (GPL-2.0-or-later) con código GPL-3.0-or-later; los assets llevan su `COPYING`. No se copió código fuente de Gutenprint al repositorio. La distribución de APK sigue sin autorizar.

## Pendiente para E5-C2

- Activity y servicio en primer plano con batería: abrir sesión, mostrar IP y código, revocar, `acknowledge`, permiso USB e hilo que llame a `runNext()`.
- APK: manifiesto (`INTERNET`, `allowBackup="false"`), assets, `.so`, firma.
- En el Moto, medir render, memoria y subida desde un navegador real, primero sin imprimir.
