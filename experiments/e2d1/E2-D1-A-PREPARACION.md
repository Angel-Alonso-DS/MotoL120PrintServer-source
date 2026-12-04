# E2-D1-A — preparación de ejecución supervisada

**Preparación: GO limitado para una primera ejecución supervisada. Ejecución diagnóstica: PENDIENTE, no autorizada ni realizada. Validación completa: NO-GO, pendiente de pruebas y de preparar aislamiento para todos los escenarios.** La autorización de esta revisión permite consultas ADB de lectura; no autoriza instalación, instrumentación, force-stop ni ejecución de la aplicación.

## Comprobaciones de preparación

En rama `dev`, con numerosos archivos sin seguimiento preservados, se leyó `INFORME.md`. Se comprobaron localmente:

| Archivo temporal | Package | SHA-256 |
|---|---|---|
| `${TMPDIR}/moto-e2d1-final-20261201/e2d1-debug.apk` | `org.motoprint.e2d1` | `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa` |
| `${TMPDIR}/moto-e2d1-instrument-final-20261201/e2d1-test.apk` | `org.motoprint.e2d1.test` | `cbb32ec8e0feb0a1598bf82d793b66c37cf19ee6fe61d6707f6712617b8e0555` |

`sha256sum` coincide con informe E2-D1. `apksigner verify --verbose --print-certs` verificó v2/v3 y certificado común SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`. `aapt dump badging`, `permissions` y `xmltree` confirman minSdk 24, targetSdk 28, Activity de app y la instrumentación `.LifecycleInstrumentation` dirigida a `org.motoprint.e2d1`; ambos manifiestos no declaran permisos. La app es depurable, backup deshabilitado, sin USB host declarado. La allowlist de compilación excluye fuentes físicas y `tools/audit-apk.py` pasó en ambos APK sin símbolos USB Android/backend físico buscados ni `.so`. Esta auditoría estática no es demostración formal de ausencia de toda vía dinámica.

Consulta limitada ADB: `adb devices -l` encontró un único dispositivo autorizado Wi-Fi, modelo Moto G (4), `${SERIAL_ADB}`; `adb -s ${SERIAL_ADB} shell getprop ro.build.version.sdk` devolvió `24`; `adb -s ${SERIAL_ADB} shell pm list packages org.motoprint.e2d1` terminó correctamente sin líneas, por lo que no se enumeraron ni el package de app ni el de test con ese prefijo en el usuario consultado. No se hizo inventario de otros usuarios Android. ADB inicialmente no pudo abrir listener en sandbox; las consultas se repitieron con acceso autorizado. No se instaló, abrió, detuvo o modificó ninguna app.

Los APK y clave están en `/tmp` y pueden desaparecer. Antes de cualquier instalación futura repetir hash, firma, manifiesto, auditoría y consulta de paquetes; ante diferencia o desaparición detenerse. Un rebuild cambia la firma/identidad y debe revisarse como artefacto nuevo.

## Secuencia propuesta: solo después de autorización explícita

1. Mantener Epson sin interacción y Print Bridge intacto. Confirmar de nuevo que se selecciona exactamente Moto B/API 24 y que no aparecen los packages E2-D1; si aparecen, detenerse y preservar datos. Crear en host un directorio de evidencia nuevo, con identificador de ejecución y hora, sin sobrescribir informes. Registrar tamaño/hash/firmas de ambos APK y resultado de consulta de paquetes.
2. Instalar únicamente las dos APK verificadas mediante `adb -s ${SERIAL_ADB} install <APK_APP>` y `adb -s ${SERIAL_ADB} install <APK_TEST>`; no usar `-r`, clear-data o uninstall. Si existe un package o falla la instalación, detenerse, no intentar reemplazarlo. La autorización para leer este informe no concede este paso.
3. Ejecutar `adb -s ${SERIAL_ADB} shell am instrument -w org.motoprint.e2d1.test/org.motoprint.e2d1.test.LifecycleInstrumentation` y guardar salida y código de retorno. Este test exige reserva=false/fakeRuns=0, cambia el permiso **simulado**, recrea Activity y verifica cero intentos. Un código de retorno por sí solo no basta: comprobar `result=PASS` y ausencia de `error` en resultado de instrumentación. Registrar fallo de monitor o timeout como inconcluso/NO-GO, no como éxito. No cubre proceso muerto ni permisos USB reales.
4. En la app, sin iniciar un trabajo, usar SAF con una copia controlada del PRN de 1.674.316 bytes, SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`; verificarlo en host antes de transferirlo por medio autorizado y volver a verificar en app. Con permiso simulado denegado, intentar revisión: comprobar reserva=false y fakeRuns=0; concederlo sin confirmar: siguen iguales. Exportar informe o registrar pantalla con hora. El permiso se pierde al reiniciar proceso: no representa la autorización USB del sistema.
5. Seleccionar **un solo escenario consumidor** para esta instalación. Por ejemplo, `PARCIAL_LENTO`, confirmar una vez, recrear la Activity durante el trabajo y después del resultado; comprobar fakeRuns=1, bytes completos y comparación, release/close simulados y rechazo de una segunda confirmación. Exportar informe. No se puede usar esta misma reserva consumida como nuevo escenario de muerte.

## Procedimiento de muerte del proceso para un escenario independiente futuro

La versión actual no dispone de mecanismo de sesiones independientes: **no borrar datos** ni reinstalar para continuar. Para ejecutar tanto muerte tras reserva como muerte tras inicio, preparar APK de paquetes distintos, con almacenamiento privado independiente, y repetir para cada uno build, revisión de manifiesto/componentes, instrumentación si aplica, hash, firma y auditoría. Esos APK aún no existen; la mera variación de package requiere revisar nombres de Activity e instrumentación y no debe improvisarse. Otra estrategia que borre datos requiere autorización independiente y queda fuera de esta preparación. Las observaciones de una instalación no certifican las demás.

Con un paquete independiente previamente auditado y autorización específica, importar el fixture y elegir `PAUSA_TRAS_RESERVA`: confirmar una vez y observar `CONFIRMADO`, reserva=true, fakeRuns=0. La pausa dura 30 s y luego el fake continúa automáticamente; si no se observa y termina el proceso dentro de la ventana, registrar inconcluso. Para el escenario posterior al inicio, usar otro paquete independiente y `PARCIAL_LENTO`; observar `TRANSFERENCIA_INICIADA` y fakeRuns=1.

Identificar PID con `adb -s ${SERIAL_ADB} shell ps` y localizar la línea cuyo nombre de proceso coincide **exactamente** con el package diagnóstico; registrar hora y PID. Enviar app a background y, con autorización para terminar ese proceso, usar `adb -s ${SERIAL_ADB} shell am kill <PACKAGE_DIAGNOSTICO>`; consultar `ps` para confirmar que desapareció. Si no desaparece, `am kill` no demuestra muerte: no inferir éxito. Si se autorizó expresamente `am force-stop <PACKAGE_DIAGNOSTICO>`, puede usarse como método alternativo y debe registrarse como terminación forzada, no muerte espontánea. No usar `pm clear`, borrar datos ni desinstalar.

Relanzar manualmente la app, volver a identificar el PID por nombre exacto y registrar hora. Se requiere observar desaparición del PID anterior y un PID nuevo distinto; si el PID se reutiliza o falta evidencia, declarar inconcluso. Verificar recuperación a incierto, reserva=true, fakeRuns=0 para pausa o 1 para iniciado, y que no aumente ni se habilite otro intento. Conservar el informe antes y después si está disponible; checkpoints son cotas anteriores, no número definitivo de bytes. Nunca inferir muerte de rotación o Home únicamente.

## Evidencias, memoria y condiciones de parada

En cada carpeta de evidencia identificar escenario, package, hashes/certificado, API, hora, salida completa de instrumentación, capturas o notas de estado, PID antes/desaparición/después, perfil, reserva, fakeRuns, bytes, errores y exportación. Los informes exportados y el PRN pueden contener información y copias adicionales; conservarlos en un destino explícito sin sobrescribir y decidir su conservación después. El informe de app es best effort y puede faltar tras muerte; ausencia de evidencia no es éxito. Heap Java es muestreado en callbacks, no pico real, RSS ni heap nativo; registrar las muestras y el método.

Detener ante hash/firma/package distinto, paquete preexistente, dispositivo ambiguo o API distinta, permiso/acción inesperados, fakeRuns >1, reserva ausente tras confirmación, trabajo iniciado sin confirmación, discrepancia del PRN, excepción, informe inservible, fallo de PID o pérdida de conexión. La ejecución solo obtiene GO diagnóstico si el escenario autorizado cumple todos sus checks; **GO de validación completa E2-D1** exige escenarios independientes y evidencia Android de recreación antes/durante/después, permisos simulados denegados/concedidos, persistencia, terminación real en los dos puntos, parciales, error/desconexión/cancelación y memoria. Ninguno de estos GO valida USB físico ni habilita impresión.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
