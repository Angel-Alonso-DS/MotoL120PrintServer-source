# E2-D1-A-R5 — Auditoría forense de instalación R1

## Resultado y alcance

**NO-GO para considerar una futura instrumentación con la evidencia actual.** Existe una discrepancia de ruta observada y se ha comunicado un hash de R1 instalado sin constancia local del origen. La auditoría no logró confirmar el estado actual ni la integridad de los datos: el primer intento ADB de esta fase falló por el sandbox. Aunque la enumeración repetida fuera del sandbox mostró el dispositivo, se detuvieron las consultas al teléfono conforme a la condición de parada ante anomalías. No se instalaron ni ejecutaron aplicaciones o instrumentación.

Evidencia nueva, sin sobrescribir la anterior: `e2d1a-r5-forense-20261201` (evidencia o artefacto local no incluido). `01-adb-devices.json` conserva la salida y exit 1 originales: ADB no pudo instalar el listener local (`Operation not permitted`). La repetición `adb devices -l`, fuera del sandbox, devolvió exit 0 y `${SERIAL_ADB} device`, modelo `Moto_G__4_`, transport 8. `02-enumeracion-fuera-sandbox.json` transcribe esa salida después del comando: su hora es la de registro, no la hora exacta de ejecución. Ninguna enumeración comprueba hashes o datos del teléfono.

## Documentación y búsqueda del origen

Se revisaron R1, R2, R3, R4, auditoría R4.2 y corrección R4.3, además de las carpetas disponibles bajo `evidencias/`. La búsqueda local de `adb install`, `adb install -r`, `install-multiple`, `pm install`, package test y APK R1 se contrastó con los informes y registros. Los procedimientos de R2 y R4 que muestran actualización R1 son instrucciones futuras condicionadas; no constituyen ejecuciones. Las evidencias históricas de instalación inicial de APK originales, con exit 0 y `Success`, se encuentran en `E2-D1-A-RESULTADOS.md` (evidencia o artefacto local no incluido). Los resultados R2 documentan que la actualización preparada no se ejecutó: `E2-D1-A-R2-ACTUALIZACION-RESULTADOS.md` (evidencia o artefacto local no incluido). No se encontró registro ejecutado de actualización R1, `install-multiple` o `pm install` en las evidencias examinadas.

Se examinó de forma dirigida el historial `.bash_history` accesible buscando líneas con instalación y el package test o nombre de APK R1: ninguna coincidencia. No se encontró `.zsh_history` accesible. El historial puede no registrar procesos, sesiones, variantes de ruta, comandos no guardados u otros usuarios; no demuestra que no se instalara. Tampoco se consultaron logs actuales de PackageManager o logcat tras la parada. No hay evidencia suficiente para atribuir la instalación a Codex, al usuario o a otro proceso, ni para afirmar que fue externa al flujo controlado. El usuario declara no haberla autorizado ni reportado: esa declaración no identifica al responsable.

## Cronología sustentada

- Evidencia inicial y R2: APK principal y test originales instalados; test en `${RUTA_APK_ANDROID}/org.motoprint.e2d1.test-1/base.apk`, SHA-256 `cbb32ec8e0feb0a1598bf82d793b66c37cf19ee6fe61d6707f6712617b8e0555`.
- R4.2, 2026-12-02 02:28:46–02:28:52 UTC: la carpeta `e2d1a-r42-20261201-202846` (evidencia o artefacto local no incluido) registra test en `-1`, hash original con ADB=0 y SHA256SUM=0; aplicación principal `-1` con hash `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`. UID/appId <ID_LOCAL> y <ID_LOCAL>, versiones efectivas 1 y 0, usuarios autorizados instalados. APK locales originales y R1 muestran el certificado auditado `<HUELLA_CERTIFICADO_LOCAL>`; para los instalados originales, la asociación de firma se infiere por igualdad de hash con los originales locales auditados.
- R4.3, 2026-12-02 02:47:11–02:47:12 UTC: `e2d1a-r43-20261201-204708` (evidencia o artefacto local no incluido) conserva app principal en `-1` con hash esperado y ambos códigos de tubería 0, y consulta de ruta del test con `${RUTA_APK_ANDROID}/org.motoprint.e2d1.test-2/base.apk`. La carpeta termina en el paso 09 y **no contiene hash del test ni dumpsys posterior**. El cambio de ruta fue observado entre esas dos capturas; no establece por sí solo qué bytes fueron instalados, momento exacto ni responsable.
- El usuario comunica que una lectura posterior del test en `-2` obtuvo `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4` con ADB=0 y SHA256SUM=0. Coincide con el SHA-256 documentado de R1; no se localizó el registro primario de esa lectura en la carpeta R4.3 y aquí se trata como **dato comunicado**, no como evidencia independientemente verificada. Si los bytes y códigos comunicados se confirman, la igualdad de hash vincularía el APK instalado al R1 local auditado, bajo la hipótesis habitual de resistencia a colisiones.
- R5: el primer `adb devices -l` falló por el socket del sandbox; la repetición fuera de este enumeró el dispositivo. No se realizaron más consultas al dispositivo por la condición de parada.

## Identidad, firmas y datos

**Últimas observaciones conservadas, no estado actual:** app principal package `org.motoprint.e2d1`, UID <ID_LOCAL>, versión 1 / `0.1-e2d1-sim`, hash esperado y ruta `-1` en R4.3; test `org.motoprint.e2d1.test`, UID <ID_LOCAL>, versión 0 y hash original en R4.2, con ruta `-2` observada en R4.3. El sufijo `-2` no identifica versión, causa ni autor. No hay dumpsys o hash de test actual adquirido en R5, y no se ha verificado certificado directamente desde el APK actualmente instalado. No se puede afirmar que UID, versiones, usuarios o datos permanezcan sin cambios en este momento.

R4.2 observó para usuario 0 preferencias vacías, `files` con solo `informe.txt` de 501 bytes igual a R2 y directorio privado del test vacío; no se observaron allí PRN ni temporales. Son datos históricos y no demuestran ausencia actual de archivos ni conservación integral de datos. Los valores volátiles `running`/`importing` no se observaron; logs best effort, condiciones de carrera y workers transitorios limitan cualquier inferencia. Usuario 10 figuraba instalado, pero sus datos privados nunca fueron inspeccionados. La captura R4.2 de procesos se filtró a una cabecera; no sirve para comparar una lista completa. No hay captura actual de `ps` en R5.

## Evaluación forense

**Demostrado por los registros:** las observaciones históricas descritas y cambio de ruta entre R4.2 y R4.3; el fallo inicial del socket ADB en R5 y la enumeración posterior transcrita. La fuente primaria conservada de R4.3 no demuestra el hash R1 del test.

**Compatible, no demostrado por los registros locales:** que se haya reemplazado el APK test por R1 entre capturas o más tarde; el hash comunicado es compatible con ello. La ruta `-2` por sí sola no prueba reemplazo ni identifica al ejecutor. Tampoco hay base para concluir que el procedimiento fue autorizado o no autorizado por otra fuente: solo consta la declaración del usuario y la ausencia de un registro local encontrado.

**Desconocido:** quién, cómo y cuándo exacto realizó el cambio; estado actual de ambos APK y firmas; datos persistentes actuales, procesos y logs; efectos de PackageManager; estado del usuario adicional. Los logs pueden rotar o desaparecer y el historial de shell es incompleto. El acceso denegado del primer intento ADB es un fallo local de entorno, no prueba de alteración del teléfono.

**Integridad actual: indeterminada.** Se requiere, en una fase posterior autorizada y tras resolver expresamente el fallo local y el criterio de parada, capturar secuencialmente rutas dinámicas, dumpsys, hashes de ambos APK con ambos códigos de salida, datos permitidos de usuario 0, informe y `ps` completo; comparar con R2/R3/R4 y auditar la firma mediante igualdad de bytes con APK local verificado o por evidencia adecuada. Puede examinarse `logcat -d` de solo lectura si está disponible, conservando su salida y limitación de rotación, sin atribuir responsabilidad sin evidencia. Se deben detener consultas ante nuevas anomalías y mantener fuera de alcance los datos privados del usuario adicional.

**NO-GO para considerar instrumentación futura en este momento:** faltan confirmación independiente actual de identidad y datos, investigación de la discrepancia y evaluación de riesgos. Esta conclusión no valida E2-D1 ni autoriza instalación o LifecycleInstrumentation. La auditoría se detiene aquí.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
