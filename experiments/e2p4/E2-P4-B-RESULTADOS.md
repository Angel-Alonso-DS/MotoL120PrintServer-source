# E2-P4-B: backend USB Android encapsulado detrás de PhysicalAuthority

Ejecutado el 2026-12-13 en host, en la rama `e2p4-b-android-backend` (desde `3fde48d`). Sin APK, manifest, Activity, receiver, ADB, hardware, transferencia ni impresión.

## Hechos

- E2-P4 ya no depende de E2-P1: [`UsbContracts.kt`](src/org/motoprint/e2p4/UsbContracts.kt) copia sus interfaces y `EpsonSelector`; la secuencia de `PhysicalUsbTransport` es ahora el transporte privado de [`PhysicalAuthority.kt`](src/org/motoprint/e2p4/PhysicalAuthority.kt). `OpenOnlyDiagnostic` no se copió.
- [`UsbHostFacade.kt`](src/org/motoprint/e2p4/UsbHostFacade.kt), sin imports de Android: fachada, puerto sobre la fachada (clave `deviceName#deviceId`, `SecurityException` → `PERMISSION`, sin `claim` forzado) y `UsbPermissionRequester`, que `PhysicalAuthority` no usa.
- Permiso solo para la L120: `request(key)` devuelve `NOT_SELECTED`, sin llamar a `requestPermission`, si `EpsonSelector` no selecciona exactamente esa clave entre los dispositivos enumerados. Una clave repetida sigue dando `AMBIGUOUS`; dos Epson con claves distintas dan `NOT_SELECTED`.
- Composición Android: [bases propias](android/src/org/motoprint/e2p4android/AndroidPhysicalStores.kt) `e2p4-authority.db` y `e2p4-custody.db` con inicialización explícita, y [fábrica](android/src/org/motoprint/e2p4android/AndroidPhysicalFactory.kt) con `AndroidUsbHost` privado y reloj `SystemClock.elapsedRealtimeNanos`.

## Resultado host

`tools/test.sh` terminó con código 0:

- `PhysicalAuthority: 35 cases PASS`, los de E2-P4-A; en sus pruebas solo se quitó el import de E2-P1.
- `USB backend: 19 cases PASS`: conversión de vistas, claves duplicadas, dispositivo ausente, `SecurityException`, `claim` no forzado, requester (R01–R05) y autoridad sobre la fachada mock.
- Acceso externo rechazado a `Capability`, `CountedTransport`, `FacadeUsbPort` y al constructor de `UsbPermissionRequester`; jar integrado sin clases de test ni de E2-P1; sin miembros no privados de puerto, fachada o transporte en `PhysicalAuthority` y el requester.

## Scripts

`tools/test.sh` y `compile.sh` buscan solo con `grep -E`, exigen sus herramientas al empezar, fallan si una comprobación negativa termina en error de búsqueda (código 2 o más) y empiezan con una autoprueba que debe detectar un patrón presente. En `test.sh` se comprobó que aborta sin `grep` y con un `grep` sustituido que siempre sale con 0, 1 o 2.

Los scripts de E2-P4 nunca usaron `rg`, así que los PASS de E2-P4-A en `3fde48d` siguen válidos. Los de E2-P3 sí lo usan en comprobaciones negativas ([duda abierta](../../docs/CONTINUIDAD.md)); no se modificaron.

## Android (API24)

Ejecutada por el usuario en su entorno, con Kotlin 2.3.21, OpenJDK 25.0.4+7, `android-36.1` y build-tools 37.0.0:

```sh
BUILD_DIR=<nuevo> ANDROID_JAR=$SDK/platforms/android-36.1/android.jar \
ANDROID_BUILD_TOOLS=$SDK/build-tools/37.0.0 bash experiments/e2p4/android/tools/compile.sh
```

```
E2-P4-B component compile, separation and dex min-api 24 PASS
```

Límite: compilación contra los stubs del SDK 36.1 con `--min-api 24`; no demuestra comportamiento en Android 7.

## Herramientas

Kotlin 2.3.21 (`-jvm-target 1.8`), OpenJDK 25.0.4+7, sqlite-jdbc 3.51.1.0 (del paquete de Android Studio en Nix), slf4j-api 2.0.17 (de Gradle 9.8.0 en Nix), `android-36.1` y build-tools 37.0.0 para `compile.sh`.

## Límites

- Sin hardware. `AndroidUsbHost`, las bases Android y el reloj no se han ejecutado; las pruebas usan una fachada mock.
- El constructor de `PhysicalAuthority` sigue admitiendo un puerto del llamador, y las interfaces de puerto y fachada son públicas. La separación impide obtener el puerto real, no usar la autoridad con uno propio.
- `internal` es una restricción de Kotlin; en la JVM esos constructores y clases no quedan ocultos.
- La restricción del permiso se basa en VID/PID y descriptor: no distingue la L120 concreta de otro dispositivo que presente los mismos.
- El selector y los contratos están duplicados con E2-P1, que no se modificó y conserva su `PhysicalUsbTransport` público.
