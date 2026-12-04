# E1-B — Resultado en Moto G (4)

**GO acotado a generación local en este teléfono.** Se recuperaron mediante ADB los dos archivos sintéticos generados anteriormente por la aplicación E1-B y se verificaron en NixOS. Los bytes de ambos son iguales y coinciden con E0. Esta conclusión no valida el transporte USB ni la impresión física.

El [procedimiento anterior](E1B-PREFLIGHT-AND-PROCEDURE.md) documenta el estado previo a la prueba: en ese momento no había un teléfono disponible. Este informe registra la evidencia posterior sin modificar la APK ni volver a ejecutar la aplicación. Observaciones depuradas (evidencia o artefacto local no incluido).

## Dispositivo y aplicación

Un único dispositivo ADB estaba autorizado. `getprop` informa modelo **Moto G (4)**, API **24**, ABI `armeabi-v7a,armeabi`; `/proc/cpuinfo` informa ARMv7 y características `neon` y `vfpv4`. La APK instalada de `org.motoprint.e1b` se leyó a través de ADB sin guardar una copia ni registrar la ruta de instalación; tamaño 5.436.188 bytes y SHA-256 `e128357484d60826416ae1b1c92cfd68474ffa2544a91666985afdc81877ab3f`, igual al artefacto E1-B auditado. No se registran números de serie ni identificadores únicos.

La interfaz E1-B ya estaba en primer plano. Una lectura filtrada de la jerarquía de pantalla indicó XML verificados, `init=0`, driver `escp2-l120` y campo de error vacío. No se conservó el volcado íntegro de pantalla. Los valores siguientes se observaron en esa interfaz; los tamaños y hashes se comprobaron además sobre archivos recuperados en NixOS.

| Medición | Ejecución 1 | Ejecución 2 |
|---|---:|---:|
| Estado | `rc=0 io=0 errno=0` | `rc=0 io=0 errno=0` |
| Raster informado | 1960 × 1291 | 1960 × 1291 |
| Bytes de salida | 1.674.316 | 1.674.316 |
| Tiempo informado | 3034 ms | 4504 ms |
| Heap nativo antes | 9.230.232 bytes | 11.334.680 bytes |
| Heap nativo después | 11.330.128 bytes | 11.333.864 bytes |
| Cambio entre muestras | +2.099.896 bytes | −816 bytes |
| Errores en interfaz | vacío | vacío |

El heap nativo son dos muestras de `Debug.getNativeHeapAllocatedSize`; **no** son el RSS ni el máximo de memoria durante el trabajo y no prueban ausencia de fugas o errores de alineación. Solo se realizaron dos trabajos observados; sus tiempos no son una medición de rendimiento sostenido.

## Archivos recuperados y análisis

`adb exec-out run-as org.motoprint.e1b cat files/e1b-1.prn` y la misma orden para `e1b-2.prn` copiaron los flujos al directorio temporal `<RUTA_TEMPORAL_LOCAL>`. Los originales permanecen en la app y las copias temporales no se añadieron al repositorio. En NixOS:

```text
$ wc -c e1b-1.prn e1b-2.prn
1674316 e1b-1.prn
1674316 e1b-2.prn
$ sha256sum e1b-1.prn e1b-2.prn
75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e  e1b-1.prn
75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e  e1b-2.prn
$ cmp e1b-1.prn e1b-2.prn
# exit 0, sin diferencias
```

El SHA-256 de E0 es el mismo. Se analizó el primer archivo mediante `test/parse-escp2 -v` de la compilación host Gutenprint 5.3.5: exit 0, stderr vacío, bloques raster con identificadores `00` 48 veces y `01`, `02`, `04` 39 veces cada uno; aparece `Job end`. Traza del analizador (evidencia o artefacto local no incluido). Es el analizador del mismo proyecto, no validación independiente ni prueba de aceptación física.

La salida de `adb logcat -d --pid=<PID>` para el **proceso E1-B actualmente activo**, filtrada localmente por `ERROR`, `FATAL` y `AndroidRuntime`, no produjo coincidencias. No se almacenó el log completo ni información de otras apps. El logcat es un buffer temporal; esta observación no garantiza que sobrevivan errores anteriores o de un proceso ya reiniciado. La interfaz no informó errores. No se encontraron archivos propios de log o métricas persistentes; los valores de heap y tiempos se recuperaron de la pantalla.

## Reproducibilidad y límites

Comandos de lectura utilizados incluyeron `adb devices -l`, `adb shell getprop ro.build.version.sdk`, `adb shell getprop ro.product.cpu.abilist`, `adb shell cat /proc/cpuinfo`, `adb shell pm path org.motoprint.e1b`, `adb exec-out run-as ... cat files/e1b-1.prn` y `.../e1b-2.prn`. Se comprobó el primer plano con `dumpsys window windows` y se extrajeron únicamente los campos E1-B de `adb exec-out uiautomator dump /dev/tty`; no se guardó la jerarquía completa. Un intento de listar con `find -printf` falló porque toybox de Android no soporta esa opción; se usó `find ... -type f`. No se utilizó root, se instaló o lanzó una app, ni se accedió a la Epson en esta verificación.

Las coincidencias de E0 y E1-B son especialmente fuertes porque se usó el mismo patrón RGB de prueba y el resultado coincide byte a byte, pero esto no certifica otros parámetros, tamaños o entradas. No se ejecutaron sanitizadores ni pruebas prolongadas; hay advertencias previas de alineación y rutas de error upstream que merecen investigación. El siguiente paso es una prueba separada y autorizada de descriptores USB, sin transferencias ni envío de datos.
