# E2-D1-A-R6 — Resultado de ejecución

**NO-GO: el preflight se detuvo en la captura de procesos. No se ejecutó desinstalación ni instalación y no se hicieron operaciones de escritura en el dispositivo.** No se ejecutó instrumentación.

## Preparación y evidencia

Repositorio `${HOME}/Documentos/GitRepos/MotoL120PrintServer`, rama `dev`; `git status --short` mostró numerosos archivos sin seguimiento ya existentes. No se hizo ninguna operación Git de escritura ni se modificó el código. Se leyeron R6, R5 y las evidencias R4.2/R4.3.

Los resultados individuales están en la carpeta nueva `e2d1a-r6-ejecucion-mtgmlbmg` (evidencia o artefacto local no incluido). Los archivos JSON 01–26 registran comandos, hora UTC, stdout, stderr y códigos; 16 y 17 incluyen ambos estados de hash, errores de ambas etapas y cantidad de bytes recibidos. Las lecturas de hash se capturaron con ADB y luego `sha256sum` sobre los bytes recibidos en host, preservando ambos códigos y evitando aceptar una entrada vacía; no se conservan los bytes completos del APK. 27 registra la excepción que detuvo el análisis de procesos. La salida completa de `ps` se conserva en `26-process-list.json`, incluidos procesos ajenos. Algunos comandos locales posteriores de lectura resumieron estos registros para este informe; no consultaron el teléfono.

## Preflight observado

- ADB enumeró `${SERIAL_ADB}` como `device`, modelo Moto G (4); versión ADB 35.0.2, API 24, build `<BUILD_LOCAL>`. La lista contenía usuarios 0 y 10 y el usuario activo consultado era 0.
- `pm path` y `dumpsys` localizaron la app principal en `${RUTA_APK_ANDROID}/org.motoprint.e2d1-1/base.apk`, appId <ID_LOCAL>, versionCode 1, versionName `0.1-e2d1-sim`; test en `${RUTA_APK_ANDROID}/org.motoprint.e2d1.test-2/base.apk`, appId <ID_LOCAL>, versionCode 0, versionName null. Ambos paquetes figuraban instalados para usuarios 0 y 10, tanto en dumpsys como en listados por usuario. El dumpsys test no mostró flag SYSTEM ni sharedUser; se observaron appId distintos. Esta revisión no certifica todas las dependencias posibles.
- Hash instalado de la app principal `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`, ADB=0, sha256sum=0. Hash instalado de test `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`, ADB=0, sha256sum=0. Este último confirma de forma independiente el valor R1 comunicado, para esta captura.
- El APK local R1 tuvo ese hash; `apksigner` informó un firmante, certificado SHA-256 `<HUELLA_CERTIFICADO_LOCAL>` y v2/v3 verificados. Badging y manifiesto confirmaron package test, target principal y SDK esperados; exit 0. La firma del test instalado se vincula por igualdad de hash con el artefacto local, sujeta a los límites de SHA-256 y de las lecturas secuenciales.
- En usuario 0 el inventario enmarcado de preferencias de la app estuvo vacío, `files` contenía solamente `informe.txt` de 501 bytes y la raíz privada del test estaba vacía. El informe coincidió con la línea base R2: SHA-256 `7cc038fd36590e62721cffc1f7895c155953a1598056a80bee3dd2d2b4a20afb`. No se observaron PRN, temporales o reservas en los directorios inspeccionados ni eventos nuevos en ese informe. Estas observaciones no prueban ausencia de trabajo volátil. El estado privado del usuario adicional sigue siendo desconocido y no fue inspeccionado.

## Anomalía y parada

`adb shell ps` terminó exit 0 y sin stderr; su salida completa contiene 409 filas. La cabecera registrada tiene ocho etiquetas (`USER PID PPID VSIZE RSS WCHAN PC NAME`), mientras que las filas incluyen un campo adicional de estado entre PC y NAME, por ejemplo `S` o `R`. El parser estricto de R4.3 esperaba ocho campos y rechazó la primera fila con `PreflightError('ps row has unexpected columns')`. Una búsqueda textual local en la captura no halló los nombres de package, pero no sustituye el análisis de columnas exigido ni demuestra ausencia de procesos derivados, workers o trabajo.

Conforme a la instrucción de detener ante una comprobación fallida o ambigua, no se adaptó el parser durante la ejecución y no se continuó al siguiente paso. La confirmación actual solicitada sobre control del dispositivo y ausencia de trabajo tampoco se incorporó como satisfecha. El preflight no alcanzó GO.

## Resultado de operaciones y línea base

- **Desinstalación:** no ejecutada.
- **Instalación:** no ejecutada.
- **Verificaciones posteriores:** no aplicables; no se dispone de hashes o estado posteriores a una desinstalación o reinstalación.
- **Usuarios 0 y 10:** ambos packages figuraban instalados en la observación de preflight; no se alteraron mediante esta tarea. El privado de usuario adicional permanece desconocido.
- **Nueva línea base:** no establecida. El appId test <ID_LOCAL> y el hash R1 anteriores son observaciones preflight, no resultados de reinstalación.

Los datos de preflight son una instantánea no atómica. No se afirma que `running` o `importing` sean falsos, y persisten los riesgos de worker transitorio, carreras y registros best effort. La condición que detuvo el proceso requiere revisión humana y una solución de análisis de `ps` apropiada antes de considerar otra ejecución. No se autoriza instrumentación por este informe.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
