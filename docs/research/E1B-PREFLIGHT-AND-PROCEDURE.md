# E1-B — Preparación y autorización de prueba

Fecha: 2026-11-23. Estado: **REQUIERE EXPERIMENTO en el teléfono**. E0 y E1-A se revisaron antes de trabajar: [auditoría](gutenprint-epson-l120-v0.1.md), [E0](e0-gutenprint-l120-resultado.md), [E1-A resultados](E1A-RESULTS.md), [dependencias](E1A-DEPENDENCIES.md) y [viabilidad](E1A-NDK-FEASIBILITY.md). No se ha instalado ni ejecutado la APK en Android, ni conectado a la impresora.

## Artefacto listo para revisión

- APK diagnóstica (evidencia o artefacto local no incluido): 5.436.188 bytes, SHA-256 `e128357484d60826416ae1b1c92cfd68474ffa2544a91666985afdc81877ab3f`; paquete `org.motoprint.e1b`, versión `0.1-e1b`/1, depurable y firmada para prueba local. Firma v2/v3 verificada por `apksigner` (exit 0). La clave temporal no es de producción y no se incluye en el repositorio.
- ABI incluida: `armeabi-v7a`; `minSdk=24`, `targetSdk=28`. La APK contiene `libgutenprint.so` y un adaptador JNI separado `libe1b.so`; ambos son ELF32 ARMv7 con NEON y nota API 24. `libe1b.so` necesita `libgutenprint.so`, `libc.so`, `libm.so` y `libdl.so`; el análisis de 108 importaciones fuertes frente a Gutenprint y los stubs públicos de API 24 no encontró ninguna faltante. Auditoría (evidencia o artefacto local no incluido), ELF JNI (evidencia o artefacto local no incluido), badging (evidencia o artefacto local no incluido).
- **Permisos solicitados: ninguno.** Salida de `aapt dump permissions` (evidencia o artefacto local no incluido). No existe permiso de red ni USB; el código de la aplicación no usa Android USB Host, ni servidores de red ni colas. Incluye el generador `testpattern` upstream, cuyo parser admite operaciones adicionales, pero la app únicamente le entrega el patrón E0 comprobado por SHA-256; no ofrece entrada de usuario al parser. No se han ejecutado operaciones de impresión.
- Hay 326 XML de Gutenprint 5.3.5 en un ZIP de assets y un manifiesto SHA-256 con las rutas relativas; manifiesto SHA-256 `4e9bb905c43a95605e6ab0444e423356382ade11bda02ec72ed2c9f79a50d339`. Los 326 XML empaquetados se contrastaron con el tarball verificado, y después se verificaron los hashes desde la APK. `l120.pattern` conserva SHA-256 E0 `3a7bf03a1573837d186eb89c45e03dc117e2a45b4e51327a97e2c2be4f434f0a`. La app valida la huella del manifiesto, archivos y patrón antes de usar el directorio privado y establece `STP_DATA_PATH` antes de inicializar; incluye `COPYING` de Gutenprint. No se ha verificado en Android la extracción ni lectura de datos.

## Preflight del dispositivo: condición pendiente

`adb devices -l` se ejecutó en modo de solo lectura y no mostró dispositivos. La ABI real, el API y las instrucciones NEON **no están confirmadas**. No instalar ni abrir la APK si no se demuestra la compatibilidad. La comprobación se hará con un único dispositivo autorizado o un `adb -s <serie>` elegido explícitamente:

```sh
adb devices -l
adb shell getprop ro.product.model
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.product.cpu.abi
adb shell cat /proc/cpuinfo
```

Comprobar Android 7/API 24, que la lista de ABI incluya `armeabi-v7a` y que el procesador ARMv7 del dispositivo indique NEON. Si las propiedades o `/proc/cpuinfo` son insuficientes, detenerse e investigar; no asumir compatibilidad por el nombre del modelo. Si aparece más de un dispositivo, fijar `-s` en **todos** los comandos y confirmar que es Moto B. No se requiere root ni acceso a la Epson.

## Procedimiento propuesto — NO ejecutado

La autorización posterior debe cubrir los siguientes pasos, después del preflight. Desde la raíz del repo, con solo el dispositivo objetivo seleccionado:

```sh
# Comprobar que el identificador no pertenece ya a otra app; si aparece, parar.
adb shell pm list packages org.motoprint.e1b
# Instalar únicamente si la comprobación anterior no muestra el paquete.
adb install experiments/e1b/artifacts/e1b-debug.apk
adb shell am start -n org.motoprint.e1b/.MainActivity
```

En pantalla pulsar **Ejecutar diagnóstico** una vez. La app verifica y extrae XML al directorio privado, intenta cargar e inicializar las bibliotecas una sola vez, comprueba `escp2-l120` y ejecuta dos trabajos con el patrón E0. Cada trabajo escribe un archivo temporal privado, controla errores y solo entonces lo renombra a `e1b-1.prn` o `e1b-2.prn`. La pantalla muestra errores, dimensiones, bytes, SHA-256, tiempos y memoria nativa antes/después; los tamaños de heap son muestras, no pico total de RSS. No se solicita red ni USB ni se envía nada a la impresora.

Tras una ejecución exitosa y si se autoriza extraer **solo estos patrones sintéticos** al host para analizarlos:

```sh
adb exec-out run-as org.motoprint.e1b cat files/e1b-1.prn > <RUTA_TEMPORAL_LOCAL>
adb exec-out run-as org.motoprint.e1b cat files/e1b-2.prn > <RUTA_TEMPORAL_LOCAL>
sha256sum <RUTA_TEMPORAL_LOCAL> <RUTA_TEMPORAL_LOCAL>
cmp <RUTA_TEMPORAL_LOCAL> <RUTA_TEMPORAL_LOCAL>
# Con la herramienta host generada en E0, analizar el primer flujo sin imprimirlo:
<RUTA_TEMPORAL_LOCAL> -v < <RUTA_TEMPORAL_LOCAL> > <RUTA_TEMPORAL_LOCAL>
```

Si hay caída, error, diferencia o escritura incompleta, detener y conservar el diagnóstico; no declarar GO. Un hash diferente de E0 no constituye por sí solo un fallo, y su igualdad no demuestra seguridad de alineación. Para identificar señales nativas sin recopilar información de otras apps se necesita un procedimiento de captura delimitado y revisado en el momento de la prueba.

Para retirar la prueba **solo si se confirmó que el paquete es el instalado en este experimento**:

```sh
adb uninstall org.motoprint.e1b
```

Android elimina los datos privados de esa app al desinstalarla. Los archivos sintéticos extraídos a `<RUTA_TEMPORAL_LOCAL>` y `<RUTA_TEMPORAL_LOCAL>` son copias del host y se pueden borrar después de conservar las evidencias deseadas. No se modifica Print Bridge ni ningún otro paquete. Si el paquete ya existía antes de la prueba, no instalar, desinstalar ni borrar sus datos.

## Construcción y pruebas efectuadas

Código y configuración: [experiments/e1b](../../experiments/e1b/). No se necesita Gradle para este prototipo: se usa `kotlinc`, D8, AAPT2, `zipalign`, `apksigner` y el NDK directamente, sin perfil de instalación. El Gradle disponible falló en servicios nativos; se evitó como dependencia. Entorno: NixOS 26.05 x86_64, Kotlin 2.3.21 del store Nix, JDK 17.0.20, SDK Android instalado localmente (plataforma 36.1, Build Tools 36.0.0 para empaquetado y 37.0.0/D8 9.2.4-dev para dex), y NDK r30 `30.0.16248370` verificado en E1-A. La primera variante de D8 8.10 emitió advertencias con Kotlin 2.3; se cambió a D8 9.2.4 y el build final no las muestra. [Tabla oficial de compatibilidad Kotlin/D8](https://developer.android.com/build/kotlin-support).

Los binarios E1-A y tarball E0 seguían presentes y sus hashes coincidieron; el build comprueba ambos y coteja los archivos fuente/XML usados contra el tarball. Si `/tmp` desaparece deben reconstruirse mediante E0/E1-A y comprobar hashes; el script no presupone que se puedan descargar automáticamente. El archivo `.so` E1-A tiene el prefijo temporal de E1-A embebido; la app lo sobrescribe con `STP_DATA_PATH` antes de `stp_init`. La construcción requiere un directorio temporal nuevo, por ejemplo:

```sh
E1B_WORK=<RUTA_TEMPORAL_LOCAL> \
E1A_WORK=<RUTA_TEMPORAL_LOCAL> \
E0_WORK=<RUTA_TEMPORAL_LOCAL> \
ANDROID_NDK=<RUTA_TEMPORAL_LOCAL> \
ANDROID_SDK=<RUTA_LOCAL> \
KOTLIN_HOME=<NIX_DEPENDENCIA> \
JAVA_HOME=<NIX_DEPENDENCIA> \
NIX_LD=<NIX_DEPENDENCIA> \
NIX_LD_LIBRARY_PATH=<NIX_DEPENDENCIA> \
bash experiments/e1b/tools/build.sh
```

Se genera una clave local nueva: por eso una recompilación puede tener un SHA de APK distinto. Las rutas son las medidas en esta máquina y deben ajustarse; no usar la clave de prueba para distribuir. El build final (evidencia o artefacto local no incluido) terminó exit 0. Los intentos anteriores registran el error de nombre ambiguo de Kotlin (log (evidencia o artefacto local no incluido)), el intérprete `/bin/bash` ausente en scripts SDK de NixOS (log (evidencia o artefacto local no incluido)), advertencias de D8 antiguo (log comprimido (evidencia o artefacto local no incluido)), y un error de lectura de script durante una edición concurrente (log (evidencia o artefacto local no incluido)); se corrigieron antes del build final.

El generador E0 original ignora el límite del buffer de fila y no comprueba el resultado de `fwrite`; se produce una **copia local** con guardas de longitud/overflow y error de escritura/límite de salida de 64 MiB, y redirección de errores al adaptador. Los fuentes originales de Gutenprint no se modifican. La prueba automatizada de host [test-host.sh](../../experiments/e1b/tools/test-host.sh), junto a [test-host.c](../../experiments/e1b/tools/test-host.c), comprobó rechazo de buffer corto, fila inválida y dimensión extrema; error de escritura y límite de tamaño; y dos generaciones cuyos SHA-256 coinciden con E0 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`. La ejecución registrada (evidencia o artefacto local no incluido) terminó con código 0: ambas entradas midieron 1960 × 1291 píxeles, 3 canales y 8 bits por canal. Es evidencia **solo en NixOS**, no de ejecución en Android. La prueba conserva el patrón y los valores E0, incluidos predeterminados del driver, pero E0 no registró todos los valores efectivos y en Android deben registrarse/contrastarse antes de comparar hashes.

No se ha ejecutado ASan, HWASan ni detector de fugas en Android, y una ausencia futura de crashes no descartará fallos de alineación. El JNI usa un mutex, limita la salida y comprueba `fflush`, `fsync`, `fclose` y bytes efectivos; la inicialización y los trabajos se serializan. Algunas rutas tempranas de error de `do_print` upstream podrían dejar variables internas sin liberar; no se ha demostrado que todas ellas sean recuperables. Los mensajes de Gutenprint se capturan, pero algunos errores del parser upstream pueden ir a stderr. Persisten limitaciones del parser, cuya interfaz global no es una API estable: debe mantenerse confinada a este diagnóstico y no aceptar patrones arbitrarios.

Una revisión detectó que la limpieza JNI podía borrar un archivo existente si la apertura fallaba. Se corrigió para borrar exclusivamente un temporal creado por la llamada. La prueba de regresión de host (evidencia o artefacto local no incluido), ejecutada con [test-cleanup.sh](../../experiments/e1b/tools/test-cleanup.sh), comprobó que el archivo previo permanece intacto cuando falla antes de inicializar y cuando `O_EXCL` rechaza el destino. Con un `JNIEnv` simulado en el host también ejecutó dos llamadas de generación del propio adaptador y ambas reprodujeron el hash E0. La prueba del callback simula un error de escritura, pero el mock JNI no cubre un fallo de escritura posterior a la creación del temporal. Ninguno de estos resultados es ejecución en Android.
