# E2-P4-A: consentimiento humano y autoridad durable (solo mocks)

Ejecutado el 2026-12-13 en host, en la rama `e2p4-physical-authority`. Sin ADB, dispositivo, impresora, transferencias USB reales, APK ni firma.

## Componentes

- [`PhysicalAuthority.kt`](src/org/motoprint/e2p4/PhysicalAuthority.kt): base SQLite propia (esquema v1, sin migraciones), solo modo `PHYSICAL`, con `authorizations`, `consents` y `execution_results`. El consentimiento vale en la sesión que lo registró y durante un TTL (120 s por defecto). Su consumo y la reserva ocurren en una sola transacción.
- Reutiliza `Custody`, `TransferController`, `EpsonSelector`, `PhysicalUsbTransport` y `UsbPermissionPort`.
- [`tools/test.sh`](tools/test.sh) (host) y [`android/tools/compile.sh`](android/tools/compile.sh) (componente y dex, sin APK).

## Notas de diseño

- La clave de dispositivo admite ASCII imprimible sin espacios (hasta 120 caracteres) para aceptar claves de `AndroidUsbPort` con `/` y `#`, que el patrón de `Authority` rechaza. La seguridad depende de que coincidan el binding, el consentimiento y la selección, no del formato.
- Alcance de la separación: `Capability` y `CountedTransport` son privados y el artefacto integrado no contiene `AndroidUsbPort`. `PhysicalUsbTransport` sigue siendo público en E2-P1, así que otro código con su propio puerto puede usarlo (queda para E2-P4-B).

## Resultado host

`tools/test.sh` terminó con código 0: `PhysicalAuthority: 35 cases PASS` (C00 de esquema y triggers, y C01–C18 con sus variantes), acceso externo a `Capability` y `CountedTransport` rechazado por el compilador, y jar integrado sin clases de test ni `AndroidUsbPort`. El mock no registró ninguna llamada a `requestPermission` en los casos de rechazo ni en el camino feliz.

La ejecución emite avisos de SLF4J sin proveedor y de carga nativa de sqlite-jdbc.

## Compilación contra API24

Ejecutada por el usuario en su entorno, que comunicó el resultado:

```sh
BUILD_DIR=<nuevo> ANDROID_JAR=$SDK/platforms/android-36.1/android.jar \
ANDROID_BUILD_TOOLS=$SDK/build-tools/37.0.0 bash experiments/e2p4/android/tools/compile.sh
```

```
E2-P4-A component compile, separation and dex min-api 24 PASS
```

Límite: compilación contra los stubs del SDK 36.1 con `--min-api 24`; no demuestra compatibilidad binaria ni comportamiento en Android 7.

## Herramientas

Para `test.sh` y `compile.sh`: Kotlin 2.3.21 (`-jvm-target 1.8`; único paquete Kotlin independiente en `/nix/store`), OpenJDK 25.0.4+7, sqlite-jdbc 3.51.1.0 (del paquete de Android Studio en Nix), `android-36.1` y build-tools 37.0.0. `test.sh` usa además slf4j-api 2.0.17; no usa el SDK Android, y `compile.sh` no usa sqlite-jdbc.

## Límites

- Solo mocks: sin hardware, sin papel. Bytes aceptados por el mock no demuestran impresión.
- El reloj por defecto es `System.nanoTime`. En Android no avanza en suspensión profunda, así que el TTL podría alargarse; la composición Android debería inyectar un `Clock` basado en `SystemClock.elapsedRealtimeNanos`.
- `humanConfirmed` y el resumen presentado los aporta el llamador; aún no hay UI que acredite la confirmación humana.
- La concurrencia se probó con dos hilos sobre una instancia, no con dos conexiones o procesos simultáneos. Las muertes de proceso se simularon con commits ambiguos e instancias nuevas.
