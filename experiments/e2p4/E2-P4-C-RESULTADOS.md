# E2-P4-C: ensayo completo en Android 7 con 0 bytes enviados

Preparado el 2026-12-13 en host, en la rama `e2p4-c-dryrun` (desde `de95a02`). La preparación se hizo sin ADB, instalación, dispositivo ni impresora, y sin la clave privada del usuario; la [ejecución en el teléfono](#ejecución-en-dispositivo-2026-12-13) es posterior y está al final. `PhysicalAuthority` y la composición de E2-P4-B no cambiaron.

## Diseño

- [`make-dryrun-factory.py`](dryrun/tools/make-dryrun-factory.py) genera en `BUILD_DIR` una copia de `AndroidPhysicalFactory.kt` cuya única llamada a `bulkTransfer` se sustituye por una excepción `WRITE` `DRY_RUN`. Exige exactamente una aparición, que el original cambie en una sola línea y una salida fuera del repositorio. Al final añade [`DryRunComposition.kt.inc`](dryrun/tools/DryRunComposition.kt.inc), así que el archivo generado no difiere del original solo en esa línea.
- [`RehearsalController.kt`](dryrun/src/org/motoprint/e2p4dryrun/RehearsalController.kt), sin Android: pasos a–g explícitos, guard atómico, sin reintentos. `prepare` verifica el PRN antes de escribir y exige bases vacías. La autorización y el consentimiento usan solo la clave que devolvió `select()`; si el dispositivo cambió desde a), rechaza.
- [App](dryrun/app/) `org.motoprint.e2p4.dryrun`: un botón por paso, receiver dinámico que solo actualiza la pantalla, trabajo en un hilo de fondo, controlador en un holder del proceso, registro `e2p4c-events.db` y PRN como asset. El resultado solo se muestra con g.
- [`build.sh`](dryrun/tools/build.sh) y [`audit-apk.py`](dryrun/tools/audit-apk.py): la auditoría lee las referencias de método del DEX, no solo cadenas. Antes de `d8`, [`check-usb-calls.sh`](dryrun/tools/check-usb-calls.sh) exige que `openDevice`, `claimInterface`, `releaseInterface` y `requestPermission` solo aparezcan en `AndroidUsbHost`, y `getDeviceList` solo en esa clase o en `MainActivity` (que no lo usa).

### Clave del vínculo

La composición de ensayo crea un único puerto sobre `AndroidUsbHost`, se lo pasa a `PhysicalAuthority` y entrega al controlador solo su `devices()`. La app no enumera ni calcula claves; muestra los descriptores que devuelve `select()`. Esa composición repite la de la fábrica de E2-P4-B (puerto, requester y reloj), porque la original no expone el puerto; la de E2-P4-B no cambió.

### `ValidatedSnapshot`

Tras verificar el PRN, `prepare` crea el snapshot con `ValidatedSnapshot.create`, la factoría interna al módulo, sin pasar por `Repository`. `PhysicalAuthority.issue()` vuelve a comprobar la longitud y el SHA-256 sobre el contenido antes de autorizar.

### Botones b, f y g

- **b** termina bien cuando la solicitud se envía (`REQUESTED`), no cuando el permiso se concede. El permiso lo comprueba f.
- **f** sigue habilitado después de usarse, para que la autoridad rechace el segundo intento. Si un `run` se rechaza sin consumir nada (sin permiso, consentimiento vencido), otra pulsación manual se evalúa de nuevo. No hay reintentos automáticos.
- **g** se habilita tras f y también cuando c) rechaza por bases no vacías, para consultar un ensayo anterior tras la muerte del proceso. Es de solo lectura: el resultado sale de la autoridad y el estado del consentimiento se lee de su base, porque `PhysicalAuthority` no lo expone.

## Pruebas host

`dryrun/tools/test.sh` terminó con código 0: 11 casos del controlador (D01–D07, con tres variantes de D04, más D09 guard y D10 orden y registro), D08 del transformador, autoprueba del auditor y la suite E2-P4 sin cambios (35 + 19). D01 comprueba que `authorizations.device` y `consents.device_key` son la clave de `select()`. Aparte, sobre un jar sin firmar, `check-usb-calls.sh` pasó con el código correcto y falló al inyectar un `openDevice` y un `getDeviceList` en otra clase.

## Build de verificación

Build repetido una vez tras estos cambios, con keystore temporal borrado junto con el APK (no instalado ni conservado) y `PRN_FILE=/tmp/e1b-prn-review.pmYEoS/e1b-1.prn` (1.674.316 bytes, SHA-256 `75ffab7b…355e`):

```
USB platform calls confined to org.motoprint.e2p4android.AndroidUsbHost (getDeviceList also allowed in org.motoprint.e2p4.dryrun.MainActivity)
dex=['classes.dex'] methods=24468 forbidden=[] missing=[] native=[]
assets/e1b.prn sha256=75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e
APK audit PASS
APK bytes=6451663 sha256=e19aa4454d820b758e895926941fc4c48f4a2b6b6382b22a209b9da5326f264b
Certificate bytes=756 sha256=<HUELLA_CERTIFICADO_LOCAL>
E2-P4-C dry-run build PASS
```

El hash del APK es del build temporal y no sirve para una instalación; la huella del certificado está sanitizada.

Herramientas: Kotlin 2.3.21 (`-jvm-target 1.8`), OpenJDK 25.0.4+7, sqlite-jdbc 3.51.1.0, slf4j-api 2.0.17, `android-36.1`, build-tools 37.0.0, Python 3.

## Límites

- "0 bytes" significa que el APK no contiene ninguna llamada a `bulkTransfer` ni `controlTransfer` (auditoría estática, no prueba de ejecución). `openDevice`, `claimInterface` y `releaseInterface` sí son operaciones USB reales, y Android hace su propio tráfico de control.
- `UNCERTAIN` con `llamadas=1` registra el intento de escritura, no un envío. `leidos=16384` son bytes leídos del snapshot.
- El número de aperturas no se guarda en la autoridad: solo consta en el registro de eventos. `force=false` está en el código, no se observa en el teléfono.
- Las pruebas host y el build no ejecutan la app; lo observado en Android 7 es solo el recorrido descrito en la ejecución en dispositivo.
- Sin papel ni impresión; no demuestra envío, papel ni color.

## Procedimiento propuesto en el teléfono

Escrito antes de la ejecución; lo ocurrido está en la sección siguiente.

1. **Build definitivo** con la clave local de pruebas (`BUILD_DIR` nuevo; conservar el PRN fuera de `/tmp`):
   ```sh
   BUILD_DIR=<nuevo> PRN_FILE=<prn> E2P4C_KEYSTORE=<keystore> E2P4C_KEY_ALIAS=<alias> \
   ANDROID_JAR=$SDK/platforms/android-36.1/android.jar ANDROID_BUILD_TOOLS=$SDK/build-tools/37.0.0 \
   bash experiments/e2p4/dryrun/tools/build.sh
   ```
   con `JAVA_HOME`, `KOTLIN_HOME`, `E2_SIGN_STORE_PASSWORD` y `E2_SIGN_KEY_PASSWORD` exportadas. Anotar tamaño y SHA-256 del APK y del certificado.
2. **Comprobaciones previas, ADB de solo lectura:** `adb devices -l`; `getprop ro.build.version.sdk` (24) y `ro.product.cpu.abi`; `am get-current-user`; `pm list packages org.motoprint` (la app no debe existir); `dumpsys print` sin trabajos activos; `dumpsys battery`; `df /data`.
3. **Impresora:** L120 encendida y **SIN PAPEL**, sin trabajos de otros equipos. No modificar Print Bridge.
4. **Instalación:** verificar el SHA-256 local, `adb install <apk>` (sin `-r`), y comparar `adb exec-out cat <ruta de pm path> | sha256sum` con el anotado. Si difiere, detenerse.
5. **Ensayo,** conectando la L120 por OTG: a) comprobar VID/PID y endpoint OUT `0x04`/64; b) conceder el permiso; c) preparar; d) revisar el resumen; e) consentir; f) ejecutar antes de 120 s; g) consultar; pulsar f otra vez y volver a consultar con g. Ante cualquier resultado distinto del esperado, detenerse sin repetir.
6. **Evidencias a conservar,** fuera de Git y con permisos restringidos: hashes, salida de las comprobaciones ADB, capturas de cada paso, texto de g y copia de `databases/` (`e2p4-authority.db`, `e2p4-custody.db`, `e2p4c-events.db` y sus journals) con `adb exec-out run-as org.motoprint.e2p4.dryrun cat databases/<archivo>`. No desinstalar ni borrar datos: repetir el ensayo exige bases nuevas y una autorización aparte.
7. **Criterios de PASS:**
   - g: `estado=UNCERTAIN`, `aceptados=0`, `llamadas=1`, `leidos=16384`, `transferencia=FAILED`, `limpieza=OK` (release y close), `error=WRITE:DRY_RUN…`, `consentimiento=CONSUMED (registrados=1)`.
   - Registro de eventos: primer `RUN` con `aperturas=1 aceptados=0`.
   - Segundo `run`: `estado=REJECTED aperturas=0`, y g sin cambios.
   - La impresora no imprime ni muestra actividad de trabajo (observación del usuario).

## Ejecución en dispositivo (2026-12-13)

**Resultado: PASS**, con 0 bytes del trabajo aceptados.

### APK e instalación

- APK: 6.451.657 bytes, SHA-256 `8af496e81057ecf81a642912d2b16760defee542e2238772188e98808836633c`.
- Certificado de prueba local `<HUELLA_CERTIFICADO_LOCAL>` (CN y huella sanitizados; no es de distribución).
- Instalado solo para el usuario 0; hash verificado en `/data/local/tmp` y en `base.apk`.

### Preflight

Moto G (4), API 24, `armeabi-v7a`; L120 enumerada `04b8:005e`; sin trabajos de impresión activos.

### Pasos a–g: PASS

- Clave `/dev/bus/usb/001/002#1002`; 16 s entre el consentimiento y la ejecución.
- `aperturas=1`, `llamadas=1`, `leídos=16384`, `aceptados=0`, `transferencia=FAILED`, `limpieza=OK`, `error=WRITE:DRY_RUN`.
- Estado durable `UNCERTAIN`; un único consentimiento, `CONSUMED`.
- Dos ejecuciones posteriores `REJECTED` con 0 aperturas (eventos 16 y 20).
- Mismo PID e instancia en los 20 eventos.
- Custody contiene el snapshot de 1.674.316 bytes con el hash correcto.

### Observación humana

El diálogo de permiso del sistema se aceptó sin marcar "predeterminado". La L120 no hizo ruido ni cambió sus luces. Sin papel en la bandeja.

### Evidencia privada (no versionada)

Capturas, logcat, copias de las bases (con journal de rollback) y volcado. SHA-256 de las tres bases:

| Base | SHA-256 |
|---|---|
| `e2p4-authority.db` | `8b441268eec2fb8a1ffcd0817badf7b8f7c6e43ccc71785ebcfdf73232b6e228` |
| `e2p4-custody.db` | `007bfbd61f1993668f57d68aa3cc538bd54e07214a4141186677d6c4ec7ac192` |
| `e2p4c-events.db` | `a1e1cd9b81eb8de366f8d4e2059a0020e8097bd89d63926738a6762d46f012b0` |

### Límites

`open`, `claim`, `release` y `close` sí son operaciones USB reales. Los 0 bytes del trabajo lo son por construcción: el APK no contiene `bulkTransfer`. El ensayo no prueba entrega de datos, impresión, color ni ejecución exactamente una vez.

### Hallazgo: Print Bridge

Print Bridge (`com.goodapps.printbridge`), app de terceros, pidió por su cuenta permiso USB para la L120; se denegó. **Requisito para E2-P4-D:** verificar que no tiene permiso y detenerla durante la impresión.

### Incidencia de interfaz

El botón f muestra un mensaje genérico y el rechazo solo se ve con g. En E2-P4-D, f debe mostrar su resultado inmediato.
