# E2-D1-B — preparación de experimento aislado de instalación

**GO de preparación para revisión y eventual autorización de un experimento supervisado.** Ninguna instalación o ejecución está autorizada por esta preparación. NO-GO para afirmar comportamiento de ADB, reemplazo, persistencia o compatibilidad runtime en Moto B: nada de eso se ha probado.

## Identidad y aislamiento

Se leyeron los informes E2-D1-A y E2-D1; `git status --short` mostró cambios sin seguimiento anteriores en rama `dev`, que se conservaron. La búsqueda literal del identificador antes de crear los archivos no encontró coincidencias en el repositorio. El identificador **`org.motoprint.installprobe.e2d1b`** no es el de E2-D1 ni Print Bridge. No se ha consultado Moto B en esta fase: la ausencia del package en ese dispositivo es una precondición futura, no un hecho probado aquí.

| Artefacto | Código / identificación | SHA-256 |
|---|---|---|
| APK A (evidencia o artefacto local no incluido) | versionCode 1, versionName y pantalla `VERSION_A` | `b898398aa7a4f13651480d93abaa9b2d09ec025348ce5014bd379260aaac81a3` |
| APK B (evidencia o artefacto local no incluido) | versionCode 2, versionName y pantalla `VERSION_B` | `9ea2dcd840d1bbb76019d79878b2550f9ad06313700f25db6952c187c79cc9ca` |

Ambas usan el mismo package y certificado de prueba RSA-2048, SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`; `apksigner verify --verbose --print-certs` verificó firma v2/v3 en las dos. `classes.dex` es idéntico en ambas, SHA-256 `acf3971063416f2fbad64e85b250dad5fc8260a59b2efe653568920f2404b17b`; el código obtiene versionCode del PackageManager y muestra la identificación correspondiente. El marcador `E2D1B_MARCADOR_A` se guarda en SharedPreferences privado con `commit()` solo al pulsar el botón y se muestra al abrir la app. La presencia visual no demuestra por sí sola durabilidad ante pérdida de energía.

`aapt dump badging`, `permissions` y `xmltree` confirman minSdk 24, targetSdk 28, una Activity lanzadora, backup y depuración deshabilitados, cleartext deshabilitado, ningún permiso declarado y ningún servicio, receptor o proveedor. Revisión DEX detectó APIs de Activity, PackageManager y SharedPreferences esperadas; no detectó referencias USB, bulkTransfer, sockets/red o APIs de permisos buscadas. No hay `.so`. Es análisis estático; no prueba todos los comportamientos dinámicos ni ejecución real en Android 7.

## Construcción y preservación

Se ejecutó `experiments/e2d1b/tools/build.sh` con `E2D1B_WORK=${TMPDIR}/moto-e2d1b-build-20261201`, `ANDROID_SDK=${HOME}/Android/Sdk`, `JAVA_HOME=${HERRAMIENTA_NIX}/lib/openjdk`, `NIX_LD=/run/current-system/sw/share/nix-ld/lib/ld.so` y `NIX_LD_LIBRARY_PATH=/run/current-system/sw/share/nix-ld/lib`. El script genera una clave de prueba temporal una sola vez y firma ambos APK; compilación exit 0, con advertencias JDK de Java 8 obsoleto y acceso nativo restringido en apksigner.

Los APK originales se copiaron a `experiments/e2d1b/artifacts/` y sus hashes se verificaron tras la copia. Mientras exista, la copia original y la clave están en `${TMPDIR}/moto-e2d1b-build-20261201/`; `/tmp` puede desaparecer. Si faltan las copias temporales, usar los APK conservados en `artifacts/` y volver a verificar sus hashes y firmas. La clave es exclusivamente de prueba y tiene credencial local no versionada; no usarla para otros fines. Si se recompila sin la clave original, el script crea otra firma y hashes distintos: debe tratarse como un par nuevo, auditarlo y obtener nueva autorización para ese par. No es necesario conservar la clave para ejecutar el experimento con los APK existentes.

## Procedimiento futuro — no ejecutado

Requiere autorización explícita posterior para instalar A, interactuar con ella e intentar instalar B **sobre el paquete diagnóstico A**. Autorizar A no autoriza automáticamente la instalación de E2-D1 ni de otra aplicación. No usar `-r`, `-R`, `pm clear`, uninstall ni force-stop durante esta prueba; no tocar Print Bridge ni Epson. Antes de cualquier acción revalidar hashes y firmas, SDK/versiones/package y auditoría de estos archivos exactos; crear una carpeta de evidencias nueva. Mantener ambos APK y la app instalada para investigación posterior: no borrar datos ni desinstalar automáticamente.

1. Registrar fecha, versión del cliente `adb version` y comando exacto, `adb devices -l`, identificación inequívoca de Moto B, `getprop ro.build.version.sdk` (debe ser 24) y versión/build del sistema. Evitar guardar identificadores personales innecesarios. Consultar `adb -s <SERIAL> shell pm list packages -u org.motoprint.installprobe.e2d1b` y revisar coincidencia exacta; comprobar usuarios pertinentes. Si aparece un package o no puede establecerse ausencia, detenerse. La consulta no es bloqueo atómico contra instalaciones concurrentes: mantener control del dispositivo y volver a comprobar justo antes de instalar A.
2. Capturar comando, salida completa y exit de `adb -s <SERIAL> install <RUTA_APK_A>`, sin `-r` ni `-R`. Ante error o resultado ambiguo detenerse y consultar estado solo en lectura; no repetir automáticamente. Registrar el resultado exacto de la consulta posterior al package.
3. Consultar `adb -s <SERIAL> shell dumpsys package org.motoprint.installprobe.e2d1b` y conservar los fragmentos relevantes de package, versionCode 1, versionName, usuario y firma disponibles. Verificar identidad de APK instalada mediante ruta obtenida con `pm path` y lectura/copia verificable para cotejar SHA-256 o certificado, si los permisos lo permiten. Si no se puede demostrar identidad/firma de A, detenerse. Abrir manualmente solo la Activity diagnóstica y confirmar `VERSION_A` y `Marcador: AUSENTE`; si hay dato anterior detenerse.
4. Pulsar una vez «Guardar marcador de prueba», observar `E2D1B_MARCADOR_A` y ausencia de error de escritura; conservar captura o nota con hora. Volver a observar el dato después de salir y abrir la app de forma normal, sin forzar detención ni borrar datos. Si no se confirma, detenerse.
5. Verificar otra vez hash y firma de B y que el package instalado es exactamente el de diagnóstico, versión A. Con la autorización específica para el intento sobre A, ejecutar una sola vez `adb -s <SERIAL> install <RUTA_APK_B>`, sin `-r` ni `-R`; capturar salida completa y código del comando. No emplear tuberías que oculten el exit de ADB. No repetir por error o timeout.
6. Consultar otra vez `dumpsys package` y conservar versión e identidad; abrir manualmente la app diagnóstica para observar `VERSION_A` o `VERSION_B` y el marcador. Cotejar APK/certificado instalado si es posible. Conservar evidencia incluso si ADB da error; un error no demuestra por sí solo ausencia de cambio. Ante pérdida de conexión no volver a intentar, sino inspeccionar estado cuando sea posible y documentar la interrupción.

El comando `adb install` usa un cliente host que decide el transporte y puede añadir argumentos o elegir streaming según versión/capacidades; el gestor de paquetes remoto aplica su propia semántica. Este experimento caracteriza **la combinación concreta del cliente, ruta de instalación, APK y build de Moto B**. Para aislar causalidad sería preciso observar el comando remoto o diseñar otra comparación específica; no inferir comportamiento universal de Android 7 ni de `pm install` directamente.

## Matriz y condiciones de parada

| Resultado observado después de B | Clasificación |
|---|---|
| B instalada: versionCode 2 y `VERSION_B`, identidad/certificado cotejados | Reemplazo observado; anotar por separado si el marcador persiste o falta. |
| A sigue: versionCode 1 y `VERSION_A`, identidad cotejada, fallo o rechazo de B | Rechazo observado; anotar marcador por separado. |
| B permanece ausente pero no puede verificarse versión/identidad; timeout, salida y estado contradictorios, pérdida de conexión o evidencia incompleta | Inconcluso; no repetir automáticamente. |
| App ausente, identidad inesperada, marcador ilegible o cualquier estado anómalo | Inconcluso o fallo; conservar evidencia y detenerse. |

Detener ante dispositivo ambiguo, SDK distinto, package preexistente, diferencias de hashes/certificado, componentes inesperados, error de instalación A, marcador no confirmado, divergencia de identidad, pérdida de conexión o cualquier resultado inesperado. En particular, no usar una app de tercero como sujeto ni resolver errores borrando datos o cambiando flags. Conservar logs, hashes, versiones y capturas, diferenciando resultado de ADB, estado observado de package y persistencia.

En esta preparación no se utilizó ADB, no se accedió a Moto B o USB físico, no se instaló o ejecutó APK, no se alteró Print Bridge o E2-D1 y no se realizaron operaciones Git de escritura.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
