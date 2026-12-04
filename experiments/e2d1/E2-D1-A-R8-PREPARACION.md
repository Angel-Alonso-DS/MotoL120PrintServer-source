# E2-D1-A-R8 — Preparación de PARCIAL_LENTO

## PRN y alcance

Artefacto existente verificado: `${TMPDIR}/moto-e1b-cleanup-audit/jni1.prn` (evidencia o artefacto local no incluido), **1.674.316 bytes**, SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`. También existe `${TMPDIR}/e1b-evidence.GsYPaf/e1b-1.prn` con la misma identidad. Son archivos temporales: comprobar existencia, tamaño y hash inmediatamente antes de usarlos; no regenerar si una copia coincide. La referencia a Gutenprint está documentada en `docs/research/e1b-evidencia/moto-g4-observaciones.txt`.

R7.1 es la última línea base: instrumentación de ciclo de vida PASS, ambos APK íntegros y, durante sus aserciones, `fakeRuns=0` y `reserva=false`. Es una instantánea, no una garantía del estado actual.

## Comportamiento y resultados esperados

`ProfiledFake` implementa `physical=false` y delega exclusivamente en `FakeUsbTransport`, que acumula bytes en memoria; el perfil no abre USB físico. `TransferController` valida longitud y SHA-256 del snapshot antes de abrir el fake. `JobEngine` persiste la reserva antes de crear el worker y aumenta `fakeRuns` al abrir el fake. El permiso es simulado.

| Medida | Resultado esperado en una ejecución sin error |
|---|---|
| Importación | `PREPARADO`; 1.674.316 bytes y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`; guardado privado `files/e1b.prn`. |
| Transporte | 1.674.316 bytes leídos y aceptados; 205 llamadas a `write`. Cada llamada duerme 250 ms y acepta hasta 8192 bytes. |
| Escrituras parciales | **204** llamadas aceptan menos bytes que los solicitados y la última acepta los 3148 restantes. Deducción del controlador y el perfil para este tamaño, sin errores; la app no expone un contador separado de parciales. |
| Reserva y fake | `reserva=true`, `fakeRuns=1`; la reserva queda consumida y no debe volver a confirmarse. |
| Estado final | `SIMULACION_COMPLETADA`, `activo=false`; cierre registrado `Fake release=1 close=1`. |
| Salida | `bytesSalida=1674316`, SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`, `comparación_byte_a_byte=true`; el informe final incluye `resultado=TransferResult(...)`, llamadas, duración y `NO HAY USB FÍSICO`. |

El cálculo de parciales usa solicitudes de hasta 16.384 bytes y avance por los 8192 aceptados, no presupone un contador visible. El número exacto se infiere de la implementación; `llamadas=205` y el hash/salida registrada son la evidencia disponible, no una medición independiente de cada llamada parcial. El informe es best effort: un registro ausente no demuestra que una operación no ocurriera.

## Procedimiento futuro — no ejecutado

La siguiente prueba requiere **autorización independiente explícita** que incluya transferencia del PRN al almacenamiento compartido, importación y una sola simulación. Con Moto B bajo control del usuario, comprobar que sigue siendo usuario 0, que APK y datos relevantes coinciden con R7.1, y que no hay trabajo activo conocido, PRN existente, reserva consumida o datos inesperados. No exigir lectura imposible de booleanos volátiles; anotar incertidumbre. Revalidar la identidad local del PRN y escoger en `Download` un nombre **nuevo e inexistente** para no sobrescribir archivos. Registrar evidencia y resultados de cada paso; detenerse ante dudas.

1. Solo tras autorización, transferir la copia verificada al nombre nuevo elegido en el almacenamiento compartido del usuario 0, por ejemplo `adb -s ${SERIAL_ADB} push ${TMPDIR}/moto-e1b-cleanup-audit/jni1.prn /sdcard/Download/e2d1-r8-referencia.prn`, únicamente si se comprobó antes que el destino no existe. Registrar exit y verificar tamaño/hash del archivo transferido por una lectura de solo acceso con códigos independientes de ADB y `sha256sum`. No utilizar USB físico: la conexión ADB prevista es la red `${SERIAL_ADB}`.
2. Abrir `org.motoprint.e2d1` en usuario 0 y comprobar el encabezado **SOLO SIMULACIÓN — SIN USB FÍSICO NI IMPRESIÓN**, `fakeRuns=0`, `reserva=false` y ausencia de trabajo conocido. La apertura puede agregar eventos al informe. Pulsar **Importar patrón E1-B**, seleccionar el archivo transferido mediante el selector de documentos y esperar `PREPARADO` con tamaño y hash esperados. No continuar ante error, archivo distinto o importación no concluida.
3. Pulsar **Configurar fake** → **Parcial lento (8192 bytes, 250 ms)** y verificar `Perfil=PARCIAL_LENTO`. Pulsar **Permiso simulado: conceder** y verificar `Permiso simulado=true`. No usar otros perfiles.
4. Pulsar **Revisar y confirmar simulación única**. Verificar en el diálogo `Confirmar solo simulación`, perfil, tamaño, SHA-256 y que indique que no existe comunicación USB física. Solo si todo coincide pulsar **Confirmo simular una vez** exactamente una vez. No volver a pulsar ni repetir aun si el resultado es ambiguo.
5. Observar la pantalla y el informe hasta estado terminal. Conservar el informe, estado, métricas y hora; comprobar la tabla anterior. La UI muestra estado, perfil, aceptados, llamadas, fakeRuns, error, activo y reserva. El informe accesible `files/informe.txt` contiene importación, apertura/cierre y resultado final; **Exportar informe** usa el selector del sistema y genera un archivo adicional, por lo que solo debe usarse si se autoriza y se documenta. Las lecturas posteriores de archivos y preferencias deben compararse con la línea base inmediatamente anterior, reconociendo como esperados `e1b.prn`, `one-shot.xml` y el crecimiento del informe.

## Límite, parada y evaluación

El retraso fijo mínimo es `205 × 250 ms = 51,25 s`, más lectura, hash, persistencia, interfaz y carga del dispositivo. Usar **180 s desde la confirmación** como límite operativo, no como garantía de ejecución ni timeout implementado. El argumento de 5000 ms es por escritura; no existe timeout global automático. Si transcurre el límite sin resultado terminal, hay desconexión, reporte incompleto o estado ambiguo, conservar la evidencia disponible y detenerse sin reintentar, cancelar, hacer force-stop o limpiar datos automáticamente.

Parar antes de confirmar ante identidad/hash incorrectos, PRN o temporales no esperados, reserva ya consumida, perfil/permiso distintos, error de importación o persistencia, trabajo concurrente conocido, salida inesperada o imposibilidad de comparar. Tras confirmar, un fallo puede dejar la reserva consumida y el resultado incierto; no prometer recuperación ni reintentar.

- **PASS:** importación y una sola ejecución terminan con los valores observables de la tabla, informe coherente y sin efectos inesperados en datos inspeccionados.
- **FAIL:** una aserción o resultado observable concluyente contradice los criterios (por ejemplo estado de fallo, bytes/hash incorrectos o más de una apertura fake).
- **INCONCLUSIVE:** timeout, desconexión, evidencia ausente o inconsistente, o imposibilidad de verificar resultado; el contador inferido de parciales por sí solo no debe presentarse como medición.

**GO para solicitar autorización**, sujeto a comprobar vigencia y aceptar consumo de la reserva. No se autoriza ni se ha realizado transferencia, importación o simulación. No se ejecutó ADB ni se accedió a USB físico durante esta preparación.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
