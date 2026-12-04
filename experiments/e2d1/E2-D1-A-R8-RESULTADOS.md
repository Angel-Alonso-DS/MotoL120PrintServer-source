# E2-D1-A-R8 — Resultado funcional de PARCIAL_LENTO

**PASS.** La importación y la simulación se realizaron manualmente una sola vez, según informó el usuario; el informe y las preferencias posteriores respaldan una importación, una confirmación y una apertura del fake en el registro conservado. No se repitió ninguna de esas operaciones.

## Preflight, transferencia e importación

El preflight observó Moto B por ADB Wi-Fi, usuario activo 0, los APK y datos accesibles coherentes con R7.1: app principal SHA-256 `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa`, test R1 `703482a06b56e5c66edea1ebb363e17119cd09c12bcb0386f164cde6b13962f4`, preferencias vacías y solo informe de 1074 bytes. La pantalla inicial mostró `fakeRuns=0`, `reserva=false` y el encabezado de solo simulación.

Se verificó `${TMPDIR}/moto-e1b-cleanup-audit/jni1.prn` con 1.674.316 bytes y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`. El nombre `/sdcard/Download/e2d1-r8-referencia.prn` estaba ausente del listado de `Download`; se transfirió una vez y la lectura posterior confirmó tamaño y hash, con ADB=0 y sha256sum=0. La aplicación registró `PREPARADO` con la identidad esperada.

## Configuración y duración

El informe registra `Perfil seleccionado: PARCIAL_LENTO`, permiso simulado concedido, confirmación de un único trabajo a las **2026-12-02 00:32:40 -0600** y apertura de `FakeUsbTransport` con `fakeRuns=1`. El resultado final figura a las 00:33:33. La duración persistida del trabajo fue **52.525 ms**; el `TransferResult` registró **52.306 ms**. Las horas del informe tienen resolución de segundos y no equivalen a una medición independiente del instante exacto del toque.

| Indicador | Esperado | Observado |
|---|---:|---:|
| Bytes importados | 1.674.316 | 1.674.316 |
| Bytes leídos / aceptados | 1.674.316 / 1.674.316 | 1.674.316 / 1.674.316 |
| Llamadas `write` | 205 | 205 |
| Escrituras parciales | 204 | 204 inferidas del código y las 205 llamadas; no medidas individualmente |
| Última escritura | 3148 bytes | 3148 inferidos; no medidos individualmente |
| `bytesSalida` | 1.674.316 | 1.674.316 |
| SHA-256 de salida | `75ffab7b…cbad355e` | `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e` |
| Comparación byte a byte | `true` | `true` |
| `fakeRuns` / reserva / activo | 1 / true / false | 1 / true / false |
| `release` / `close` | 1 / 1 | 1 / 1 |
| Estado | `SIMULACION_COMPLETADA` | `SIMULACION_COMPLETADA` |

El informe conserva `TransferResult(success=true, error=null, detail=OK, bytes=1674316, calls=205, bytesRead=1674316)`, hash y comparación, además de `NO HAY USB FÍSICO`. La pantalla posterior muestra perfil, estado, métricas, `activo=false` y `reserva=true`.

## Integridad y persistencia posterior

- `files/e1b.prn` contiene 1.674.316 bytes con el SHA-256 esperado; ADB=0 y sha256sum=0. `files` contiene solo ese PRN y `informe.txt`.
- `shared_prefs/one-shot.xml` registra `used=true`, `runs=1`, perfil `PARCIAL_LENTO`, estado `SIMULACION_COMPLETADA`, bytes leídos/aceptados 1.674.316, 205 llamadas y `error=null:OK`. La reserva queda consumida.
- El informe creció de 1074 a 3068 bytes y conserva íntegro el contenido previo; sus eventos nuevos corresponden a apertura, importación, configuración y simulación. El directorio privado accesible del test sigue vacío.
- Los hashes posteriores de ambos APK coinciden con los del preflight; en cada lectura se registraron por separado ADB=0 y sha256sum=0. La identidad, versión y appId de ambos paquetes siguieron coherentes. No se inspeccionaron datos privados del usuario adicional.

## Anomalías, límites y recomendación

La primera comprobación del destino falló por el citado de una expresión shell; se verificó el nombre mediante listado de solo lectura antes de la transferencia. La navegación remota al archivo no fue fiable y el usuario realizó manualmente la importación, configuración y confirmación. El registro best effort respalda una sola ejecución, pero no sustituye una trazabilidad independiente de cada interacción manual. Las escrituras parciales son inferencias de implementación, no mediciones individuales.

Las salidas y códigos se conservaron en `e2d1a-r8-ejecucion-v_l7hvjg` (evidencia o artefacto local no incluido), sin sobrescribir evidencia anterior. No se reintentó, limpió, reinstaló ni se usó USB físico o impresión.

**Veredicto: PASS** para la prueba funcional simulada `PARCIAL_LENTO` dentro del alcance observado. Conservar PRN, informe y reserva consumida; cualquier etapa posterior requiere evaluación y autorización propias. Este resultado no autoriza transporte USB físico ni impresión.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
