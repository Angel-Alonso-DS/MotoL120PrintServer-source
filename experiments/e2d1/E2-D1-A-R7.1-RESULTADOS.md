# E2-D1-A-R7.1 — Corrección del parser y continuación de R7

## Corrección y pruebas

`parse_process_list` admite `WCHAN` vacío solo cuando la fila conserva la alineación fija observada: columnas iniciales en las posiciones esperadas, campo vacío de 11 espacios y PC, estado y nombre en sus posiciones exactas. Las filas compactas de ocho campos siguen siendo ambiguas y se rechazan; se mantienen las validaciones de campos y el cierre ante formatos desconocidos. No se modificaron APK, código Android ni evidencias anteriores.

La primera suite tuvo un fallo de prueba: se había marcado como inválido un `WCHAN` no vacío válido. Corregido ese caso, `python3 -B -m unittest discover -s experiments/e2d1/tools -p 'test_*.py' -v` pasó **46 pruebas**. Los reanálisis locales de R6, R6.2 y R7 procesaron respectivamente 409, 407 y 412 filas, sin coincidencias de nombres de los packages o derivados reconocidos. Una captura truncada en un límite de fila completa sigue sin ser detectable con certeza.

## Preflight y única ejecución

El preflight actual confirmó Moto B `device` en `${SERIAL_ADB}`, usuario 0, identidades y rutas dinámicas de ambos packages, inventarios accesibles y el informe coherentes con R6.2. Los hashes instalados fueron los esperados, con ADB=0 y sha256sum=0 para cada APK. `ps` procesó 410 filas sin coincidencias relacionadas; es una instantánea, no prueba absoluta de inactividad. PackageManager registró exactamente `org.motoprint.e2d1.test/.LifecycleInstrumentation` con target `org.motoprint.e2d1`. La fuente R1 y los argumentos compatibles con Android 7 se revisaron en R7; el usuario había confirmado control, ausencia de trabajo concurrente y aceptación de riesgos, y autorizó esta única ejecución.

Se ejecutó exactamente una vez, desde `2026-12-02T06:06:37.057903+00:00` hasta `2026-12-02T06:06:39.152775+00:00`:

```sh
adb -s ${SERIAL_ADB} shell am instrument --user 0 -w -r org.motoprint.e2d1.test/.LifecycleInstrumentation
```

ADB terminó exit 0, stderr vacío; la instrumentación reportó `result=PASS: new resumed instance, simulated permission, no fake run` e `INSTRUMENTATION_CODE: -1` (`Activity.RESULT_OK`). La salida íntegra está en `16-instrumentation.json` (evidencia o artefacto local no incluido). No se reintentó.

## Evidencia funcional

Los callbacks registraron la referencia original `bbead70`, solicitud de recreación y sus eventos `paused`, `save`, `stopped` y `destroyed`; después una nueva instancia `c499fdb` se creó con estado guardado, inició y llegó a `resumed`. El PASS de la instrumentación implica que sus aserciones comprobaron referencia distinta reanudada, `fakeRuns=0` y `reserva=false` en pantalla, concesión y posterior denegación del permiso simulado, y conservación de los valores esperados tras la recreación. Esto describe las aserciones de la prueba y no constituye observación directa continua de todos los hilos o valores volátiles.

## Comparación posterior

- `shared_prefs` de la app y raíz privada accesible del test permanecieron vacíos. `files` mantuvo solo `informe.txt`; no se observaron PRN, temporales ni reservas persistentes en los directorios inspeccionados.
- El informe conservó íntegros sus 501 bytes previos y creció a 1074 bytes con eventos esperados de inicio, creación, permiso simulado concedido, recreación y permiso denegado; no se observó evento nuevo de importación o fake.
- Los APK principal y test conservaron sus hashes `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa` y `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`, respectivamente; ambas etapas de cada lectura terminaron en 0. Los datos de package, appId, versión y presencia instalada para usuarios 0 y 10 siguieron coincidiendo con lo esperado.
- `ps` posterior analizó 412 filas sin coincidencias exactas o derivadas. No se inspeccionaron datos privados del usuario adicional; esta ausencia de coincidencias no certifica inactividad.

Durante la comprobación posterior, un error local aplicó `None` como si fuera comodín al tamaño del informe. El validador lo interpreta como valor exacto y rechazó el crecimiento esperado a 1074 bytes; la evidencia `18-post-files.json` y el error `19-post-stop.json` se preservaron. Se revisó esa captura ya adquirida y se continuaron las consultas de solo lectura restantes sin repetir instrumentación; todas concluyeron satisfactoriamente. Esto fue un error de interpretación del validador en el host, no una alteración inesperada observada en el dispositivo.

## Veredicto

**PASS** para la validación funcional de `LifecycleInstrumentation` R1 y las comprobaciones posteriores dentro de su alcance. El informe conserva la incertidumbre sobre workers transitorios, registros best effort, consultas no atómicas y datos privados del usuario adicional. El resultado no autoriza otras simulaciones, PRN, USB físico ni impresión. La siguiente etapa requiere su propia evaluación y autorización.

Las salidas completas y estados se conservan en `e2d1a-r71-lifecycle-c81ojx_j` (evidencia o artefacto local no incluido).

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
