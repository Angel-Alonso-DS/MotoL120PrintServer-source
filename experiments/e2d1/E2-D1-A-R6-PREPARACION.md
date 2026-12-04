# E2-D1-A-R6 — Preparación de reinstalación limpia

**GO para solicitar una autorización independiente y concreta**, condicionada a completar el preflight posterior y a aceptar expresamente el alcance para todos los usuarios y la posible pérdida de datos del paquete test. No es autorización de ejecución ni validación de E2-D1 o de la instrumentación. No se ejecutó ADB, desinstalación, instalación ni instrumentación en esta preparación.

## Estado inicial conocido

- R4.2 observó `org.motoprint.e2d1` con appId <ID_LOCAL>, hash `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`, y `org.motoprint.e2d1.test` con appId <ID_LOCAL>, hash original `cbb32ec8e0feb0a1598bf82d793b66c37cf19ee6fe61d6707f6712617b8e0555`; ambos figuraban instalados para usuarios 0 y 10. En usuario 0, preferencias de la app vacías, `files` con solo `informe.txt` de 501 bytes y raíz privada del test vacía. Son datos históricos.
- R4.3 conservó el hash esperado de la app principal y ruta del test `...test-2/base.apk`, pero terminó antes de registrar hash o dumpsys del test. El usuario comunicó que el hash del test era el de R1; R5 no encontró el registro primario correspondiente ni determinó el estado actual. El origen no necesita investigarse para este procedimiento, pero la discrepancia debe registrarse y el estado actual comprobarse antes de operar.
- En esta preparación se verificó localmente `experiments/e2d1/artifacts/e2d1-test-r1.apk`: `sha256sum`, `apksigner verify --verbose --print-certs`, `aapt dump badging` y `aapt dump xmltree` terminaron exit 0. Hash `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`; un firmante, certificado SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`, v2/v3 verificados. Java emitió advertencias de acceso nativo. Package `org.motoprint.e2d1.test`, `.LifecycleInstrumentation` dirigida a `org.motoprint.e2d1`, minSdk 24, targetSdk 28, versionCode/name omitidos, sin permisos declarados en el badging/manifiesto. No se afirma que esos bytes estén instalados actualmente.

## Alcance y riesgos para usuarios 0 y 10

En el [código AOSP Android 7.0 del gestor de paquetes](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-7.0.0_r1/services/core/java/com/android/server/pm/PackageManagerShellCommand.java), `uninstall` sin `--user` parte de `USER_ALL` y establece `DELETE_ALL_USERS`; `-k` activa conservación de datos. Por tanto, el procedimiento propuesto de `adb uninstall` **sin `-k` ni `--user` se debe considerar una desinstalación global para todos los usuarios**, no solo para 0. AOSP describe el comportamiento esperado, no garantiza que el firmware de Moto B sea idéntico: verificar resultados para ambos usuarios y parar ante diferencias. El [código de `pm` de Android 7](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-7.0.0_r1/cmds/pm/src/com/android/commands/pm/Pm.java) delega la operación en el servicio de paquetes.

Puede eliminarse el código del package test y sus datos privados, preferencias, bases de datos, archivos, caché y estado/permisos asociados de cada usuario, incluidos datos del invitado 10 que no fueron inspeccionados. No se puede garantizar recuperación ni afirmar que no existan. Si se requiere conservarlos o conocerlos, detener y resolverlo por un procedimiento separado autorizado; no acceder por esta preparación al privado de 10. El uso de `-k` no es adecuado para la línea base limpia propuesta. La eliminación global afecta al test de ambos usuarios; la nueva instalación se pretende global y debe comprobarse por separado para 0/10, no presumirse por `Success`.

La app principal es un package y appId distintos; el comando propuesto no la nombra. Eso no garantiza que PackageManager no termine o altere su proceso ni excluye efectos indirectos: una operación sobre test puede interrumpir trabajo de la app objetivo. No existe prueba previa de desinstalación/reinstalación limpia en Moto B. La ausencia de actividad visible y de archivos no demuestra `running=false` o `importing=false`; persisten workers transitorios, carreras y logs best effort. Si el usuario no acepta los riesgos o hay evidencia de trabajo concurrente, no proceder.

## Preflight mínimo previo a solicitar ejecución

Con permiso vigente de consultas de solo lectura, control del dispositivo y una carpeta de evidencia **nueva**, registrar para cada paso hora UTC, argv, stdout y stderr completos y exit; ejecutar secuencialmente y detener ante el primer error o ambigüedad. Esto es un procedimiento futuro; no se ha ejecutado aquí.

1. Verificar único `device` esperado `${SERIAL_ADB}` y modelo; ADB host, API `24`, build `<BUILD_LOCAL>` y usuarios autorizados. Comprobar que no hay otros usuarios afectados inesperados y que el usuario 0 es el previsto.
2. Consultar `pm path` y `dumpsys package` de ambos packages, `pm list packages --user 0` y `--user <USUARIO_LOCAL>`; registrar rutas obtenidas dinámicamente, appId, versiones, estado por usuario y si el test es una app de sistema. Exigir el package principal exacto y appId <ID_LOCAL>; el test exacto y estado coherente. Si hay UID compartido, dependencias inesperadas, package de sistema, usuarios adicionales o lectura ambigua, detener. El appId <ID_LOCAL> es histórico para el test, no una exigencia posterior a reinstalación.
3. Con las rutas recién observadas, calcular SHA-256 de cada APK instalado con `adb -s ${SERIAL_ADB} exec-out cat <RUTA_OBSERVADA> | sha256sum`, capturando inmediatamente **ambos** valores de `PIPESTATUS` en Bash y las salidas separadas. Exigir ADB=0, sha256sum=0, formato válido y hash app principal `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`. Test: registrar el hash real; si no es el R1 comunicado o hay discrepancia nueva, detener y revisar. Una tubería con hash de entrada vacía o solo exit de sha256sum no sirve. El path `-1`/`-2` no determina versión ni firmante.
4. Repetir auditoría local del APK R1 inmediatamente antes: hash, firma con un firmante y v2/v3, package/target/SDK/manifiesto y certificado esperados; registrar salidas y exit. Si algo difiere, detener, no reconstruir ni sustituir el artefacto en esa operación.
5. Inventariar de forma estrictamente de lectura las preferencias y `files` accesibles de la app principal y raíz privada del test para usuario 0; conservar informe y hashes de archivos legibles; comparar con R2/R4.2 sin borrar, recuperar ni crear datos en el teléfono. Verificar ausencia de PRN o temporales nuevos, reserva o eventos de importación/simulación. Capturar `ps` íntegro y revisar nombres exactos/derivados según R4.3. Registrar estado privado del usuario adicional como desconocido. El coordinador R4.3 aún espera el path y hash originales del test, por lo que **no sirve como preflight completo sin adaptación o revisión manual** ante la discrepancia conocida.
6. Reconfirmar que el usuario no ha iniciado trabajo, mantiene el control y acepta pérdida de datos test de todos los usuarios y riesgo residual de PackageManager. El estado no es atómico ni prueba los booleanos en RAM. Si hay evidencia de trabajo, datos nuevos no explicados, cambios o incertidumbre incompatible con el criterio contextual de R3, parar.

En Bash, para una futura lectura de hash, capturar los estados antes de cualquier otro comando, por ejemplo:

```bash
adb -s ${SERIAL_ADB} exec-out cat "${ruta_apk_observada}" | sha256sum
estados_tuberia=("${PIPESTATUS[@]}")
```

Registrar además stderr de ADB y de `sha256sum` por separado con un capturador revisado; la ilustración sola no conserva esas salidas. No aceptar una ruta no obtenida y validada en el mismo preflight.

## Procedimiento exacto futuro — no ejecutado

Solo después de autorización explícita independiente que incluya **borrado de datos del test para todos los usuarios**, con preflight aceptado y evidencia nueva, realizar una sola vez:

```sh
adb -s ${SERIAL_ADB} uninstall org.motoprint.e2d1.test
```

Registrar comando, hora, salida completa y exit; exigir `Success` y exit 0. Ante error, desconexión o resultado ambiguo, detener sin reintentar ni instalar. Tras éxito, consultar `pm list packages --user 0` y `--user <USUARIO_LOCAL>` y `dumpsys package`, y verificar que el package test ya no está instalado para ninguno y que el principal conserva identidad y estado observable. Una respuesta inesperada o ausencia no demostrable detiene el procedimiento. No asumir que el sistema conserva o borra cualquier dato inaccesible que no se haya verificado.

Si y solo si la desinstalación y esas comprobaciones son inequívocas y la misma autorización cubre la instalación, realizar una sola vez:

```sh
adb -s ${SERIAL_ADB} install experiments/e2d1/artifacts/e2d1-test-r1.apk
```

Registrar argv, hora, salida y exit; exigir `Success` y exit 0. No usar `-r`, `-k`, downgrade ni otro package. Ante fallo o resultado ambiguo, detener sin reintentar, restaurar ni ejecutar instrumentación. La desinstalación ya es irreversible desde el punto de vista de los datos no respaldados; no existe rollback implícito.

## Comprobaciones posteriores y nueva línea base

1. Repetir identidad de dispositivo, usuarios y `dumpsys package` de ambos; obtener nuevas rutas de `pm path`. Exigir package principal, appId <ID_LOCAL> y versión coherentes, y test con identidad R1, versión efectiva observada y UID/appId válido. Registrar UID test nuevo y comparar con <ID_LOCAL> histórico **sin exigir igualdad**; comprobar que no se comparta indebidamente con app principal.
2. Verificar instalación test para usuarios 0 y 10 mediante listados y estado por usuario en dumpsys. Si no coincide con el alcance autorizado, detener; no cambiar el estado del usuario automáticamente. No inspeccionar datos privados de 10.
3. Leer ambos APK por sus rutas nuevas con captura separada de exit ADB y SHA256SUM: app principal debe conservar `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa` y test debe coincidir con R1 `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`. Vincular certificado por igualdad de bytes con R1 local cuyo certificado se revalidó; no interpretar keyset como certificado. Revalidar hash local si hay duda de carrera o cambio.
4. Comparar inventarios y bytes o hashes accesibles de la app principal con la línea base inmediatamente anterior, incluido informe; registrar nuevos datos accesibles del test y `ps` completo. Cualquier cambio inesperado de app principal, pérdida o ambigüedad implica parar. Un inventario vacío del test no prueba que no existan datos inaccesibles, ni garantiza estado del usuario adicional.
5. Registrar nueva línea base solo si todo lo anterior coincide: fecha, rutas actuales, hashes/certificado inferido, appId/UID y versiones observados, estado de ambos usuarios, inventarios y límites. No afirmar que hay estado conocido del usuario adicional ni ejecución validada. No arrancar app, `LifecycleInstrumentation`, simulación ni impresión.

## Condiciones generales de parada

Dispositivo/serial/API/build/usuarios inesperados; ADB offline, error o salida incompleta; hash, firma, identidad o package distinto; falta de consentimiento para pérdida de datos del test para 0/10; test de sistema o UID compartido; actividad concurrente conocida; PRN, temporales o datos de app principal inesperados; logs o inventarios imposibles de comparar; cualquier error o resultado ambiguo de desinstalación/instalación; instalación no visible para usuarios esperados; hash posterior distinto o cambios inexplicados en app principal. Detener antes del siguiente paso, conservar evidencia y no reintentar automáticamente.

**Veredicto:** GO condicionado para solicitar autorización con estos términos; NO-GO para ejecutar ahora. La futura instrumentación exige autorización y evaluación independientes.
