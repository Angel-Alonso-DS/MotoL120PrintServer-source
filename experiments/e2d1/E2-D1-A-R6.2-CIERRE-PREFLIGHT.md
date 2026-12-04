# E2-D1-A-R6.2 — Cierre del preflight

| Comprobación | Resultado actual |
|---|---|
| Dispositivo y usuarios | `${SERIAL_ADB}` en estado `device`, modelo Moto G (4), API 24, build `<BUILD_LOCAL>`; usuarios 0 y 10, usuario activo 0. |
| App principal | `org.motoprint.e2d1`, appId <ID_LOCAL>, versionCode 1 y versionName `0.1-e2d1-sim`; ruta actual `${RUTA_APK_ANDROID}/org.motoprint.e2d1-1/base.apk`. Instalada para usuarios 0 y 10. |
| Test R1 | `org.motoprint.e2d1.test`, appId <ID_LOCAL>, versionCode 0 y versionName null; ruta actual `${RUTA_APK_ANDROID}/org.motoprint.e2d1.test-2/base.apk`. Instalada para usuarios 0 y 10. |
| SHA-256 app | `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`; lectura ADB=0 y sha256sum=0. |
| SHA-256 test | `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`; lectura ADB=0 y sha256sum=0. Coincide con el APK local cuya firma y certificado se verificaron en R6. |
| Datos accesibles del usuario 0 | Preferencias de app vacías; `files` contiene solo `informe.txt` de 501 bytes; raíz privada del test vacía. Informe idéntico al conservado en R6; sin indicios nuevos de PRN, temporales, reservas, importaciones o simulaciones en lo inspeccionado. |
| Procesos | Captura completa válida, 407 filas analizadas con el parser R6.1; ninguna coincidencia exacta o derivada para los dos packages. Resultado informativo, no prueba de ausencia de trabajo. |
| Usuario 10 | Presencia de paquetes comprobada; datos privados fuera de alcance y desconocidos. |

Los comandos, salidas completas, errores y códigos están en la nueva carpeta de evidencia (evidencia o artefacto local no incluido); no se sobrescribieron las anteriores. Las lecturas de hash y `sha256sum` se ejecutaron secuencialmente sobre los bytes recibidos y registran códigos separados.

## Discrepancias respecto a R6

No se detectaron cambios en identidades, rutas, versiones, appId, estado por usuario, hashes ni datos persistentes inspeccionados. R6 no pudo analizar `ps`; ahora se analizó una captura nueva. El número de filas del sistema cambió de 409 a 407, variación que no identifica por sí sola un cambio de los paquetes objetivo.

## Estado observable y riesgos residuales

R1 continúa instalado según su hash. Las consultas son una instantánea no atómica: no observan directamente los booleanos volátiles del engine, pueden pasar por alto workers transitorios y dependen de registros best effort. La ausencia de coincidencias de `ps` no demuestra inactividad; el almacenamiento privado del usuario adicional no se inspeccionó. Sigue pendiente la confirmación humana actual de control del dispositivo y ausencia de trabajo concurrente. Ejecutar instrumentación puede iniciar o recrear componentes y modificar estado y logs, y requiere evaluación y autorización separadas.

## Veredicto

**GO condicionado para solicitar autorización de `LifecycleInstrumentation`**: las comprobaciones de lectura solicitadas son coherentes; antes de cualquier autorización o ejecución debe recibirse la confirmación humana pendiente y evaluarse el riesgo residual y la vigencia de la instantánea. Este resultado no ejecuta ni autoriza instrumentación. El procedimiento de reinstalación R6 queda abandonado; no se instaló ni desinstaló ninguna aplicación.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
