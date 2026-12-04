# E2-D1-A-R4.2 — Auditoría independiente de las 31 verificaciones

## Identificación y alcance

La única carpeta R4.2 compatible con el `PASS: 31 verificaciones` comunicado por el usuario es `e2d1a-r42-20261201-202846` (evidencia o artefacto local no incluido): contiene exactamente los 31 JSON consecutivos esperados, con horas UTC del 2 de diciembre de 2026 02:28:46–02:28:52, sin errores y con los comandos del plan. La única otra carpeta R4.2, `e2d1a-r42-20261201-202418`, contiene solo el primer paso y no es compatible con ese PASS. La relación con el PASS es la identificación del único candidato compatible más el resultado declarado: **no existe una transcripción de consola conservada que vincule independientemente la línea PASS con la carpeta**. Los JSON tampoco registran el resultado individual del validador; el orden y la presencia del paso siguiente son indicios de que el anterior pasó, no una firma de auditoría. No hay un segundo candidato compatible conocido.

Se leyeron completos los 31 JSON y los validadores y se reprodujeron los 31 validadores actuales sobre las salidas archivadas, con un ejecutor simulado y sin ADB: 31 aceptados. Esto confirma que las salidas actuales satisfacen el código actual, no que el código ejecutado entonces sea criptográficamente idéntico ni que los datos continúen vigentes. Todas las salidas tienen exit 0; stderr está vacío salvo advertencias Java de acceso nativo en 18, 23 y 28, permitidas por el diseño. No se ejecutaron comandos en Moto B.

## Matriz de verificaciones

Cada fila identifica su JSON por número y nombre; allí consta el argv completo, salida íntegra conservada, hora y códigos. Para abreviar, `A` representa `adb -s ${SERIAL_ADB}`, `SDK` `${HOME}/Android/Sdk/build-tools/36.0.0`, `OA` `${TMPDIR}/moto-e2d1-final-20261201/e2d1-debug.apk`, `OT` `${TMPDIR}/moto-e2d1-instrument-final-20261201/e2d1-test.apk` y `R1` el APK `experiments/e2d1/artifacts/e2d1-test-r1.apk`. `V` indica validación reproducida aceptada; la suficiencia siempre se limita al instante y al alcance indicados. Ninguna fila por sí sola autoriza actualización.

### Identidad y conexión ADB — 01–05

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 01 `adb-devices` — dispositivo | `adb devices -l` | Un registro `${SERIAL_ADB} device`, modelo Moto_G__4_, transport 8; V exige dispositivo esperado único y autorizado. Identifica serial de transporte, no identidad criptográfica. |
| 02 `adb-version` — host | `adb version` | 35.0.2-android-tools; V comprueba versión esperada. No demuestra propiedades del teléfono. |
| 03 `android-api` — API | `A shell getprop ro.build.version.sdk` | `24`; V compara entero. No identifica por sí solo firmware. |
| 04 `android-build` — build | `A shell getprop ro.build.display.id` | `<BUILD_LOCAL>`; V compara línea exacta. No garantiza autenticidad. |
| 05 `android-users` — usuarios | `A shell pm list users` | Solo 0 `PERFIL_PROPIETARIO` con `running` y 10 `Invitado` sin ese marcador; V exige IDs 0/10 y 0 running. La falta de marcador no inspecciona datos ni demuestra estado futuro del 10. |

### Aplicación instalada — 06–08

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 06 `path-app` — ruta | `A shell pm path org.motoprint.e2d1` | Exactamente `${RUTA_APK_ANDROID}/org.motoprint.e2d1-1/base.apk`; V exige una sola línea exacta. Instantánea. |
| 07 `package-app` — identidad | `A shell dumpsys package org.motoprint.e2d1` | Package, UID <ID_LOCAL>, codePath, versionCode 1, versionName `0.1-e2d1-sim` e installed=true para usuarios autorizados coinciden y V los exige. La salida registra keyset 75 y firma abreviada, no el certificado SHA-256; el parser usa búsquedas de texto y no verifica todos los campos de dumpsys. |
| 08 `sha256-app` — bytes instalados | `A exec-out cat ${RUTA_APK_ANDROID}/org.motoprint.e2d1-1/base.apk` → host `sha256sum` | SHA `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`; ADB=0 y sha256sum=0 por separado, formato `hash  -`; V exige ambos y digest exacto. El digest esperado excluye entrada vacía y, salvo colisión SHA-256, lecturas parciales distintas; no se registra longitud. |

### Instrumentación original instalada — 09–11

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 09 `path-test` — ruta | `A shell pm path org.motoprint.e2d1.test` | `${RUTA_APK_ANDROID}/org.motoprint.e2d1.test-1/base.apk`, línea única esperada; V. |
| 10 `package-test` — identidad | `A shell dumpsys package org.motoprint.e2d1.test` | UID <ID_LOCAL>, codePath esperado, versionCode 0, versionName null y installed=true para 0/10; V. Keyset 75 no es certificado y la presencia instalada para 10 no inspecciona sus datos. |
| 11 `sha256-test` — bytes instalados | `A exec-out cat ${RUTA_APK_ANDROID}/org.motoprint.e2d1.test-1/base.apk` → host `sha256sum` | SHA `cbb32ec8e0feb0a1598bf82d793b66c37cf19ee6fe61d6707f6712617b8e0555`; ADB=0 y sha256sum=0 independientes, formato exacto; V. Mismo límite de longitud/colisión de 08. |

### Preferencias, archivos, informe y procesos — 12–16

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 12 `main-shared-prefs` | `A shell run-as org.motoprint.e2d1 sh -s -- shared_prefs r41-preflight main_shared_prefs`, colector por stdin | BEGIN/END completos, exit interno 0, count 0; V exige inventario vacío. Inspección inmediata no recursiva de usuario 0. |
| 13 `main-files` | Mismo colector `run-as org.motoprint.e2d1`, argumentos `files r41-preflight main_files` | Una entrada `informe.txt`, file, 501 bytes, END count 1; V exige exactamente ese inventario. No inspecciona otros directorios ni RAM. |
| 14 `test-home` | Mismo colector `run-as org.motoprint.e2d1.test`, argumentos `. r41-preflight test_home` | BEGIN/END, count 0; V acepta solo vacío. Es la raíz privada accesible a run-as de usuario 0, no usuario adicional. |
| 15 `report-exact-r2` | `A shell run-as org.motoprint.e2d1 cat files/informe.txt` | Salida coincide con informe R2 archivado de 501 bytes y SHA `7cc038fd36590e62721cffc1f7895c155953a1598056a80bee3dd2d2b4a20afb`; V compara texto UTF-8 con línea base comprobada. La captura decodifica con reemplazo; aquí la línea base válida y comparación exacta respaldan los bytes observados, no eventos no registrados. |
| 16 `process-list` | `A shell ps` | JSON conserva solo encabezado; el adaptador filtra nombres exactos de ambos paquetes. V solo exige stdout no vacío y encabezado basta incluso si hay procesos objetivo: **falso PASS posible para ausencia de procesos**. No se preserva salida original completa; no descarta nombres derivados ni workers transitorios. No demuestra `running=false` ni `importing=false`. |

### APK local original de aplicación — 17–21

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 17 `original-app-sha256` | `sha256sum OA` | Digest igual al de 08; V exige formato y hash. Vincula por bytes el APK local con el leído en 08, sujeto a SHA-256 y carrera entre lecturas. |
| 18 `original-app-apksigner` | `java -jar SDK/lib/apksigner.jar verify --verbose --print-certs OA` | Salida `Verifies`, v2/v3 true, un firmante, certificado esperado; V exige digest de signer 1 y v2/v3. Advierte Java por stderr; V permite cualquier stderr, una limitación. |
| 19 `original-app-badging` | `SDK/aapt dump badging OA` | Package app, code 1, nombre versión esperado, min 24/target 28 y sin permisos visibles; V verifica identidad/code/SDK y ausencia de `uses-permission`, no versionName. |
| 20 `original-app-manifest` | `SDK/aapt dump xmltree OA AndroidManifest.xml` | Manifiesto app sin instrumentación ni permisos, Activity declarada; V comprueba package, ausencia de instrumentación y `uses-permission` por texto, no audita todas las propiedades del árbol. |
| 21 `original-app-no-usb-backend` | `python3 experiments/e2d1/tools/audit-apk.py OA` | `classes.dex`, lista prohibida y bibliotecas nativas vacías; V busca frase PASS y exit 0. Búsqueda estática de símbolos concretos, no prueba ausencia de toda vía física o comportamiento runtime. |

### APK local de instrumentación original — 22–26

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 22 `original-test-sha256` | `sha256sum OT` | Digest idéntico al de 11; V. Igualdad vincula evidencia instalada y local, con límites de hash y tiempo. |
| 23 `original-test-apksigner` | `java -jar SDK/lib/apksigner.jar verify --verbose --print-certs OT` | `Verifies`, v2/v3 true, un firmante y certificado esperado; V, con el mismo límite de stderr que 18. |
| 24 `original-test-badging` | `SDK/aapt dump badging OT` | Package test, versionCode/name omitidos, min 24/target 28 y sin permisos visibles; V interpreta code omitido como 0 y comprueba package/SDK/permisos. El code 0 efectivo también se observó en 10. |
| 25 `original-test-manifest` | `SDK/aapt dump xmltree OT AndroidManifest.xml` | Package test, `.LifecycleInstrumentation`, target app y sin permisos visibles; V comprueba package, presencia de instrumentación/target y ausencia de `uses-permission`; no exige nombre de clase ni ausencia de otros componentes. |
| 26 `original-test-no-usb-backend` | `python3 experiments/e2d1/tools/audit-apk.py OT` | Un DEX, sin símbolos prohibidos buscados ni `.so`; V por exit/frase. Alcance estático limitado como 21. |

### APK local R1 — 27–31

| Paso y propósito | Comando | Observación contrastada, validador y límites |
|---|---|---|
| 27 `r1-sha256` | `sha256sum R1` | `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`, esperado; V. Identifica el archivo en ese instante, no su estado actual. |
| 28 `r1-apksigner` | `java -jar SDK/lib/apksigner.jar verify --verbose --print-certs R1` | `Verifies`, v2/v3 true, un firmante y certificado esperado; V. No hay prueba de aceptación de la actualización por PackageManager. |
| 29 `r1-badging` | `SDK/aapt dump badging R1` | Package test, code/name vacíos, min 24/target 28, sin permisos visibles; V exige esos datos. No verifica versión efectiva instalada de R1. |
| 30 `r1-manifest` | `SDK/aapt dump xmltree R1 AndroidManifest.xml` | Package test, `.LifecycleInstrumentation`, target app, sin activity/service/receiver/provider ni permisos; V exige package/target, presencia instrumentation y ausencia de esos componentes y permisos. No exige clase exacta ni un parser XML estructural. |
| 31 `r1-no-usb-backend` | `python3 experiments/e2d1/tools/audit-apk.py R1` | Un DEX, lista de símbolos buscados y `.so` vacías; V. No demuestra seguridad runtime ni comportamiento de toda dependencia. |

## Integridad y firma

08/17 y 11/22 vinculan los APK instalados con sus originales locales por hashes coincidentes; 27 identifica R1. Los dos hashes provenientes del dispositivo incluyen explícitamente ambos estados 0 y coinciden exactamente con valores no vacíos esperados. El cálculo del hash no conserva longitud ni bytes crudos, pero el digest esperado excluye una entrada vacía o distinta/incompleta bajo la suposición usual de resistencia a colisiones SHA-256; no basta simplemente con exit 0 de `sha256sum`.

18/23/28 registran exit 0 de `apksigner`, `Verifies`, un firmante, v2 y v3 verdaderos y certificado SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`. La firma instalada se infiere mediante igualdad de bytes con los originales locales, no mediante el keyset numérico de dumpsys. El validador comprueba signer #1 y v2/v3, pero no exige explícitamente `Number of signers: 1`, ni restringe stderr; la salida real sí muestra uno y las advertencias Java citadas. No garantiza compatibilidad efectiva de instalación ni preservación de datos.

## Comparación con R2/R3 y procedencia

**Observado en R4.2:** para usuario 0, preferencias vacías, solo informe de 501 bytes en `files`, raíz privada de test vacía e informe igual a R2. No aparecen PRN, temporales ni reserva en esos directorios inspeccionados. Usuarios 0/10 figuran en PackageManager y 0 en ejecución. El registro filtrado de 16 contiene solo cabecera; no es salida completa de `ps`.

**R2/R3:** la línea base de R2 coincide con informe y estructura inspeccionada; R3 documentó preferencias vacías, solo informe, sin PRN/temporales y proceso principal vivo en ese momento. La diferencia de observación de proceso frente a 16 no permite reconstruir qué ocurrió entre capturas ni inferir inactividad. R3 solo propuso ausencia de trabajo razonablemente sustentada para considerar autorización, no certeza de RAM. La falta de `one-shot.xml` permite inferir valores persistentes por defecto desde el código, no leer los booleanos volátiles. Un log es best effort y no registra necesariamente cada acción.

**Declarado por el usuario:** no abrió la aplicación principal, importó PRN ni inició simulaciones después de la instrumentación fallida. Es información contextual y no telemetría del teléfono. **Desconocido:** indicadores volátiles, todos los hilos, actividad entre consultas, datos privados del invitado 10, e intervenciones o cambios posteriores a la captura. No se afirma `running=false` ni `importing=false`.

## Auditoría del coordinador y pruebas

- `run_r4_readonly.py` crea un directorio nuevo y registra comandos, resultados y horas; filtra `ps` antes de persistirlo. En excepción local escribe `repr` y termina con código 1, pero ese JSON no conserva argv, nombre de archivo ni hora. La excepción detiene pasos posteriores.
- `r4_live_preflight.py` construye callbacks diferidos; `r4_inventory.py:run_fail_fast` los ejecuta secuencialmente y para ante exit no cero, salida vacía o excepción/fallo del validador. ADB con exit no cero se detiene; exit 0 con contenido inesperado se detiene cuando el validador correspondiente lo detecta. No todas las propiedades relevantes están verificadas: destaca `ps`; los parsers de package y manifiesto usan coincidencias de texto y no son validadores estructurales completos.
- El ejecutor captura separadamente exit de ADB y `sha256sum`; `validate_digest_pair` exige ambos cero y formato/digest exactos. Existe posible bloqueo si stderr de ADB llena su tubería antes de que termine `sha256sum`, porque se drena después; no convierte un fallo en PASS, pero puede impedir terminar sin timeout.
- `collect_inventory.sh` emite BEGIN/ENTRY/END y estado/conteo; incluye entradas ocultas, no sigue symlinks y falla ante nombres no admitidos. El parser rechaza vacío, truncamiento, formato erróneo, duplicados, errores remotos o conteos incoherentes. El inventario no es atómico: entradas que aparecen o desaparecen durante glob/stat pueden escapar o causar fallo. Los registros 12–14 demuestran que el protocolo y `stat` funcionaron para estos directorios en esta ejecución de Android 7; los vacíos no ejercitan todos los tipos/nombres, y las pruebas exhaustivas del script usan shell host, no prueban todas las variantes de Toybox/Android.
- `adb_devices.py` exige un único serial esperado en estado device. Esto no autentica criptográficamente el dispositivo. `_validate_apk_static` exige huella del primer firmante y v2/v3; los datos concretos también declaran un solo firmante, pero el validador no exige ese número. `audit-apk.py` busca cadenas concretas en DEX y `.so` empaquetados: puede omitir implementación indirecta, renombrada u ofuscada.
- Pruebas host `python3 -B -m unittest discover -s experiments/e2d1/tools -p 'test_*.py' -v`: **39 OK**. Cubren, entre otros, protocolo de inventario y anomalías, estados de ADB y ambos extremos de hash, y errores simulados en cada uno de los 31 pasos con parada posterior; la regresión comprueba resolución del marcador apksigner y excepción local. Son fixtures y pruebas de host: no validan simultaneidad real, todas las variantes Android ni la ausencia de procesos; el caso de solo encabezado pasa actualmente.

## Hallazgos y riesgos

| Severidad | Hallazgo y efecto |
|---|---|
| Alta | Paso 16 no comprueba ausencia o estado de procesos y acepta encabezado solo; la evidencia se filtra antes de guardarse. Cualquier interpretación de su PASS como verificación de ausencia de actividad es falsa. Esto impide dar por satisfecho ese criterio de forma automática. |
| Media | No hay captura persistida de la línea global PASS ni resultados individuales del validador; la carpeta se identifica como único candidato compatible y se revalidó, pero el vínculo con la consola y la versión de código no es independiente ni criptográfico. |
| Media | Las lecturas son secuenciales, no atómicas; hay ventana de carrera y los campos volátiles no son observables. Un worker transitorio y fallos de logs best effort pueden no dejar señal. Usuario 10 privado no inspeccionado. |
| Media | Firmas: el validador no impone exactamente un firmante ni controla stderr; la evidencia concreta sí muestra uno y advertencias Java. Análisis de manifiesto/DEX es parcial y no garantiza comportamiento runtime. |
| Baja | Posible bloqueo por stderr de la tubería; excepciones locales no conservan argv/UTC. El recolector en Android quedó ejercitado solo con los casos efectivamente observados. |

**Riesgos de actualización:** PackageManager podría terminar o alterar el proceso principal aunque se actualice el paquete de test; interrupción de trabajo no observado podría dejar resultados inciertos. No hay prueba previa de actualización exitosa con `adb install -r` en Moto B. Firma igual y separación de UID no garantizan conservación de datos ni continuidad de proceso, especialmente para usuario adicional.

**Riesgos de ejecución posterior de instrumentación:** es una operación separada: puede iniciar o recrear Activity, modificar estado de proceso y escribir registros. El análisis estático de R1 y un eventual éxito de actualización no validan su ejecución, ni E2-D1, ni autorizan instrumentación.

## Veredicto y condiciones

**NO-GO** para tomar el PASS como autorización o declarar completo el criterio de estado: existe una falsa validación posible en el paso 16, la captura `ps` es filtrada y no se ha demostrado directamente ausencia de actividad. Los demás resultados registrados respaldan las observaciones delimitadas arriba; no se afirma que haya evidencia positiva de trabajo activo. El criterio contextual de R3/R4 puede sustentar posteriormente una decisión de riesgo, pero no sustituye el requisito de resolver expresamente esta limitación.

Para considerar una actualización en una fase posterior se requiere:

1. Resolver y documentar el alcance del control de procesos, su comparación con R3 y el tratamiento de nombres derivados, sin equiparar proceso ausente a ausencia garantizada de workers. Preservar evidencia suficiente y evaluar explícitamente cualquier salida o cambio inesperado.
2. Repetir inmediatamente antes, con autorización de lectura vigente y evidencia nueva, el preflight completo de identidad, hashes, firmas, usuarios, archivos e informe; verificar resultados y estados de tubería, detener ante cualquier discrepancia, desconexión, concurrencia conocida o imposibilidad de comparación. Las observaciones aquí son históricas.
3. Reconfirmar declaración de ausencia de interacción y control del dispositivo; aceptar explícitamente el criterio contextual de R3 y los riesgos residuales de RAM, carreras, registros best effort, usuario adicional y efectos de PackageManager. No afirmar valores volátiles observados.
4. Verificar integridad de los artefactos en el momento y acordar seguimiento posterior de APK, UID y datos inspeccionables. Obtener autorización separada para cualquier actualización; la ejecución posterior de R1 requeriría otra autorización y evaluación.

Esta auditoría no preparó ni ejecutó un comando de instalación, no ejecutó ADB ni preflight, no accedió al USB y no cambió el coordinador ni las evidencias previas.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
