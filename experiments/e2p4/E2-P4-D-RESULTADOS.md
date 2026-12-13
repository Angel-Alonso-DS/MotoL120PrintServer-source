# E2-P4-D: primera impresión física a color

Preparado el 2026-12-13 en host, en la rama `e2p4-d-print` (desde `15d7704`). La preparación se hizo sin ADB, instalación, dispositivo ni clave privada; la [ejecución en el teléfono](#ejecución-en-dispositivo-2026-12-13) es posterior y está al final.

## Diseño

- `PhysicalAuthority` admite `writeTimeoutMs` (5000 por defecto, entre 1000 y 120000; fuera de rango no construye) y lo pasa a `TransferController`. Es el único cambio en esa clase.
- [`make-dryrun-factory.py`](dryrun/tools/make-dryrun-factory.py) `--mode dryrun|print` (por defecto `dryrun`). Ambos exigen una sola llamada a `bulkTransfer` y añaden la misma composición; su único parámetro es el tiempo de espera. `print` no toca la fábrica y usa 60000 ms. La salida de `dryrun` es idéntica byte a byte a la de `15d7704`.
- En la salida de `print`, los nombres `DryRunPhysical…` y el comentario de la composición (que habla de E2-P4-C y de "minus the transfer") son los de la composición compartida y **no describen ese build**. Se conservan para no alterar la salida de `dryrun`.
- [App](print/app/) `org.motoprint.e2p4.print`, "E2-P4-D Impresión L120". Reutiliza `RehearsalController` con una configuración (autorización y trabajo `e2p4d-print`, texto del resumen) y el `EventLog` de C con el archivo `e2p4d-events.db`.
- f muestra al terminar estado, aperturas, llamadas y aceptados; mientras corre, todos los botones están deshabilitados. No hay cancelación: la parada de emergencia es apagar la L120.
- La app mantiene la pantalla encendida mientras hay un paso en curso, para que el apagado automático no suspenda el teléfono durante el envío.
- Print Bridge se gestiona en el procedimiento, no en código.
- [`build.sh`](print/tools/build.sh): antes de `d8`, `bulkTransfer`, `openDevice`, `claimInterface`, `releaseInterface` y `requestPermission` solo pueden estar en `AndroidUsbHost`, y `bulkTransfer` es obligatorio allí. La [auditoría](dryrun/tools/audit-apk.py) `--print` lo exige y mantiene las demás prohibiciones.

Los fuentes de `dryrun/` cambiaron para compartirse; el APK instalado en E2-P4-C corresponde a los fuentes anteriores, no a los de esta rama.

## Pruebas

`print/tools/test.sh` terminó con código 0:

- W01–W02: 5000 por defecto y 60000 configurado en cada `bulkOut`; fuera de rango no construye.
- F01–F04: trabajo sintético de 1.674.316 bytes. Completo en 103 llamadas con los bytes recibidos idénticos al origen y segundo `run` `REJECTED`; `-1` en la primera escritura y a mitad, y una escritura corta seguida de fallo, quedan `UNCERTAIN` con el recuento parcial y sin reintento; texto inmediato de f.
- G01–G02: modo `print` y referencia de `dryrun`.
- Suites de E2-P4-C (11 casos, D08, auditoría) y E2-P4 (35 + 19).

Sobre jars sin firmar, `check-usb-calls.sh --require-bulk` pasó con el build de impresión, falló sin `bulkTransfer` y falló al inyectarlo en otra clase.

Build de verificación con keystore temporal, borrado junto con el APK. Hubo **dos ejecuciones**: la primera se detuvo en la comprobación de la etiqueta, que buscaba un formato distinto del que escribe `aapt2`; se corrigió y la segunda dio PASS:

```
dex=['classes.dex'] methods=24486 forbidden=[] missing=[] native=[]
assets/e1b.prn sha256=75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e
APK audit PASS
application: label='E2-P4-D Impresión L120' icon=''
APK bytes=6455759 sha256=f43143e7da7a4a48ed45691a8e08732181fc74c85abf2594a0a5c1533d56a500
E2-P4-D print build PASS
```

Ese APK no sirve para instalar; el definitivo tendrá otro hash.

## Límites

- Las pruebas host usan un mock: no demuestran el comportamiento de `bulkTransfer`, del teléfono ni de la impresora; lo observado en ellos es solo la ejecución descrita al final.
- `COMPLETED` significa que USB aceptó todos los bytes, no que haya papel impreso ni color correcto.
- Si `bulkTransfer` agota el tiempo devuelve -1 y puede haber transferido parte: `aceptados` es entonces una cota inferior.
- El tiempo de espera es por llamada (60 s); no hay límite total.
- No se ha comprobado qué devuelve una escritura en curso al apagar la L120.
- La pantalla encendida no impide que alguien pulse el botón de encendido o cambie de aplicación. La app no usa un servicio en primer plano.
- No garantiza ejecución exactamente una vez: bases nuevas (reinstalar o borrar datos) permiten otra impresión.

## Procedimiento propuesto

Escrito antes de la ejecución; lo ocurrido está en la sección siguiente.

1. **Build definitivo** con la clave local de pruebas (`BUILD_DIR` nuevo; copiar antes el PRN fuera de `/tmp`):
   ```sh
   BUILD_DIR=<nuevo> PRN_FILE=<prn> E2P4D_KEYSTORE=<keystore> E2P4D_KEY_ALIAS=<alias> \
   ANDROID_JAR=$SDK/platforms/android-36.1/android.jar ANDROID_BUILD_TOOLS=$SDK/build-tools/37.0.0 \
   bash experiments/e2p4/print/tools/build.sh
   ```
   con `JAVA_HOME`, `KOTLIN_HOME`, `E2_SIGN_STORE_PASSWORD` y `E2_SIGN_KEY_PASSWORD` exportadas. Anotar tamaño y SHA-256 del APK.
2. **Preflight, ADB de solo lectura:** `adb devices -l`; `getprop ro.build.version.sdk` (24) y `ro.product.cpu.abi`; `am get-current-user`; `pm list packages org.motoprint` (`org.motoprint.e2p4.print` no debe existir); `dumpsys print` sin trabajos activos; `dumpsys battery` (con OTG el teléfono no carga); `df /data`.
3. **Print Bridge:** `adb shell dumpsys usb` para ver qué permisos de dispositivo USB existen (y `dumpsys package com.goodapps.printbridge` para su UID). Después, a elección del usuario, `adb shell pm disable-user --user 0 com.goodapps.printbridge` o desinstalarla. Hacerlo **antes** de conectar la L120.
4. **Preparación física:** una sola hoja carta en la bandeja; niveles de los tanques revisados a ojo; L120 encendida, sin errores, y conectada por OTG. Comprobar que está enumerada como `04b8:005e` (`dumpsys usb`), sin copiar su número de serie.
5. **Instalación:** verificar el SHA-256 local, copiar a `/data/local/tmp`, comparar el hash (`adb exec-out cat <ruta> | sha256sum`), `adb shell pm install --user 0 <ruta>` y comparar el hash de `base.apk`. Si algo difiere, detenerse.
6. **Ejecución,** sin salir de la app ni apagar la pantalla: a) comprobar VID/PID y endpoint OUT `0x04`/64; b) conceder el permiso **sin** marcar "predeterminado"; c) preparar; d) comprobar "IMPRESIÓN REAL: SE ENVIARÁN 1.674.316 BYTES"; e) consentir; f) imprimir antes de 120 s y esperar el resultado; g) consultar. Solo si fue `COMPLETED`, pulsar f otra vez para comprobar `REJECTED` y volver a consultar con g. Si f devuelve otra cosa, detenerse.
7. **Parada de emergencia:** apagar la L120. No hay botón de cancelación.
8. **Evidencias,** fuera de Git y con permisos restringidos: capturas, logcat, **foto del papel**, hashes, preflight y copia de `databases/` (`e2p4-authority.db`, `e2p4-custody.db`, `e2p4d-events.db` y sus journals) con `adb exec-out run-as org.motoprint.e2p4.print cat databases/<archivo>`. No desinstalar ni borrar datos.
9. **Al terminar:** desconectar la L120 y, si se desactivó Print Bridge, `adb shell pm enable com.goodapps.printbridge`.
10. **Criterios de PASS:**
    - Técnico: `COMPLETED`, `aceptados=1674316`, `aperturas=1`, `limpieza=OK`, `consentimiento=CONSUMED` y segundo `run` `REJECTED` con 0 aperturas.
    - En papel, confirmado por la persona: bandas de color C, M e Y visibles.
11. **Si el resultado es `UNCERTAIN`** (o g muestra `RESERVED`/`STARTED` tras cerrarse la app): **no reintentar**. Apagar la L120, conservar las evidencias y el papel tal como quedó, documentar y decidir.

## Ejecución en dispositivo (2026-12-13)

**Resultado: PASS**, técnico y en papel.

### APK e instalación

- `org.motoprint.e2p4.print`: 6.455.753 bytes, SHA-256 `39bcf6a9dd5adf3fcbf5717473409b8c68d28f63c5f55d85a461a5e389e5a5dd`.
- Certificado `<HUELLA_CERTIFICADO_LOCAL>` (clave de prueba local, no de distribución).
- Instalado solo para el usuario 0; hash verificado en `/data/local/tmp` y en `base.apk`.

### Preflight

API 24; L120 enumerada `04b8:005e`; sin trabajos de impresión activos. Permisos USB previos: solo el UID de la app de ensayo E2-P4-C (sin `bulkTransfer`). Print Bridge sin permiso, detenida y desactivada con `pm disable-user` durante la prueba. Sin preferencias de dispositivo.

### Ejecución

- `COMPLETED`: 1 apertura, 103 llamadas, 1.674.316 bytes leídos y aceptados; `transferencia=SUCCESS`, `limpieza=OK`, `error=null`.
- Un único consentimiento, `CONSUMED`, usado a los 20,8 s.
- Transferencia de 29,0 s (eventos 11→12) con `writeTimeoutMs=60000`, sin agotar el tiempo de espera.
- Segunda ejecución `REJECTED` con 0 aperturas (evento 16).
- Mismo PID e instancia en los 16 eventos; snapshot con el hash correcto.

### Papel: `PAPER_CONFIRMED_BY_HUMAN`

Esta confirmación consta solo en este informe; las bases no la registran.

- Una hoja carta con el patrón de prueba de Gutenprint en la parte superior izquierda: degradados amarillo, magenta y cian, franja negra, escalas de grises y bandas azul, verde y roja.
- Diálogo de permiso aceptado sin marcar "predeterminado".
- En la segunda pulsación de f la impresora no reaccionó.

**Corrección:** la posición esperada que se anticipó (tercio inferior derecho) era errónea; el patrón salió arriba a la izquierda. No indica un fallo.

### Evidencia privada (no versionada)

Capturas, logcat, copias de las bases, volcado y foto del papel. La foto no se publica (metadatos).

| Archivo | SHA-256 |
|---|---|
| `e2p4-authority.db` | `e36b51964c20ceca9c0151c95d905ff0ca27557b0da25f2f8e8489b8f9be70ca` |
| `e2p4-custody.db` | `10c8860c7e7e23f042f6de478b8e75b9b9b98c0277ba33f7c15b680b0745c49b` |
| `e2p4d-events.db` | `c25762ac9ad3ee6ffdf072fd23f27ec2a3f0bb1472461c29f70d570053b856db` |
| foto del papel | `1b3a2ac0c3fc5794d18d81a1909e01e5e4f653db5937c73138e90b10a3a46fc3` |

### Límites

Una sola impresión controlada. No evalúa la fidelidad de color frente a una referencia; no prueba exactly-once general, resistencia a pérdida de energía ni atomicidad entre bases; no hay servidor LAN. La aceptación USB y el papel se acreditan por separado.
