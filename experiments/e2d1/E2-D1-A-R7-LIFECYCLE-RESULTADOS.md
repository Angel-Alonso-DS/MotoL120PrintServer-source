# E2-D1-A-R7 — Resultado de LifecycleInstrumentation R1

**INCONCLUSIVE: la instrumentación no se inició porque el preflight mínimo quedó incompleto.** No se consumió la autorización mediante una ejecución y no se realizó ningún reintento.

## Preflight

Moto B apareció como `device` en `${SERIAL_ADB}` y usuario activo 0. Las consultas de ambos packages y rutas dinámicas fueron coherentes con R6.2; ambos hashes instalados coincidieron con los esperados y registraron ADB=0 y sha256sum=0. Preferencias y archivos accesibles de usuario 0 coincidieron con R6.2, incluido el informe. No se inspeccionaron datos privados del usuario adicional.

La captura íntegra de `ps` terminó exit 0 y stderr vacío; 411 filas tienen nueve campos, pero una fila tiene ocho porque `WCHAN` aparece vacío. El parser validado R6.1 exige nueve campos en todas las filas y rechazó la salida con `PreflightError('ps row has unexpected columns')`. Esto es una limitación de análisis de herramienta ante la salida observada, no evidencia de actividad anómala del dispositivo. No se infirió ausencia de procesos ni estado de `running`/`importing`. Por la parada no se consultó el registro de componentes en esta ejecución y el preflight no alcanzó GO.

El código fuente R1 revisado inicia la Activity, comprueba reserva y fakeRuns, concede y deniega permiso simulado, solicita recreación y espera una instancia distinta reanudada; no importa PRN ni inicia el fake. Las opciones `--user`, `-w` y `-r` figuran en la ayuda de [AOSP Android 7](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-7.0.0_r1/cmds/am/src/com/android/commands/am/Am.java). El componente efectivo no se verificó por PackageManager debido a la parada.

## Resultado y comparación posterior

El comando autorizado `adb -s ${SERIAL_ADB} shell am instrument --user 0 -w -r org.motoprint.e2d1.test/.LifecycleInstrumentation` **no se ejecutó**. No hay resultado ni estados de instrumentación, aserciones evaluadas, stack trace, o evidencia nueva de recreación. No se realizaron verificaciones posteriores a instrumentación porque no hubo ejecución; los valores anteriores corresponden únicamente al preflight.

La evidencia está en `e2d1a-r7-lifecycle-njwmtyzl` (evidencia o artefacto local no incluido), incluidos stdout íntegro de `ps` y el error del parser. No se instalaron ni desinstalaron APK, no se inició ni detuvo ninguna aplicación y no se modificó código.

## Veredicto y siguiente etapa

**INCONCLUSIVE**, no PASS ni FAIL funcional. Revisar de forma aislada el formato de `ps` con `WCHAN` vacío y su validación fail-closed, sin alterar la evidencia; después evaluar un nuevo preflight y la vigencia de la autorización antes de cualquier ejecución. La captura no demuestra ausencia de trabajo transitorio ni observa valores volátiles del engine.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
