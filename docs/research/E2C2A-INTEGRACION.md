# E2-C2A — Integración y auditoría previa a hardware

**Resultado: GO acotado para compilación, separación de capacidades y pruebas simuladas; REQUIERE EXPERIMENTO para E2-C2B; NO-GO para E2-C2C y transmisión física.** E2-C2B y E2-C2C requieren autorizaciones humanas independientes. No se instaló ni ejecutó la APK, no se utilizó ADB ni se abrieron dispositivos USB durante E2-C2A. Ninguna prueba autoriza transmitir a la Epson.

## Integración y límites

- [Controlador compartido](../../experiments/e2c1/common/src/org/motoprint/e2c1/Core.kt): sin cambios; crea snapshot privado y verifica longitud/hash antes de abrir, no relee el original, entrega copias de hasta 16.384 bytes, maneja parciales, timeout, cancelación, desconexión y resultados estructurados. Marca incierto un fallo físico a partir de la primera llamada y no reintenta el trabajo.
- [UsbBridge.kt](../../experiments/e2c2a/bridge/src/org/motoprint/e2c2a/UsbBridge.kt): `PhysicalUsbTransport` implementa la interfaz del controlador mediante `UsbOperations`. Exige una configuración expuesta, VID/PID, clase del dispositivo 0 o 7, interfaz 0 alterna 0 clase 7/1/2 y un endpoint 04 BULK/64; verifica permiso y conexión, abre, reclama con `false` y limita escritura/timeout. Usa un bloqueo de proceso y `close` libera, cierra y desbloquea. Debe usarse a través del controlador: este garantiza llamar `close` incluso si el `open` del bridge falla parcialmente.
- [AndroidUsbOperations.kt](../../experiments/e2c2a/physical/src/org/motoprint/e2c2a/AndroidUsbOperations.kt): implementación Android del adaptador, compilada aparte; recorre la única configuración con `UsbConfiguration`, no cambia configuración ni alterna y encapsula `openDevice`, `claimInterface(..., false)`, `bulkTransfer`, release y close. Sus operaciones se probaron mediante un doble de `UsbOperations`, no ejecutando esta clase Android. Compilación y simulación no validan HAL/controlador ni garantizan estado físico.
- [Diagnóstico](../../experiments/e2c2a/diagnostic/src/org/motoprint/e2c2a/MainActivity.kt): fuentes separadas heredadas de E2-B; permite identificar, pedir permiso, abrir, reclamar, liberar y cerrar tras una acción explícita. Exige única configuración y registra su ID; valida endpoint sin enviar datos. Exporta eventos mediante selector de documentos. Eventos están en memoria hasta exportación; el diagnóstico se ejecuta en hilo principal y podría bloquear la interfaz si USB tarda.

La condición «una sola configuración» es conservadora: no prueba cuál está activa, ni que la alterna 0 esté activa. El ID observado por E2-A no se encuentra en la evidencia local; el diagnóstico original exportado tampoco. **No se llama a `setConfiguration` ni a `setInterface`.** Antes de transmisión se debe cotejar la configuración observada y la selección efectiva. Si hay más de una configuración, se rechaza en lugar de elegir o modificarla. La exclusión de concurrencia es por proceso; una futura integración física debe impedir acceso directo al backend o de otros procesos. El controlador no fija el hash E1-B como política del backend: la futura variante debe imponerlo, confirmar explícitamente el trabajo y añadir registro persistente; esta APK no contiene ese flujo.

## APK y seguridad

APK E2-C2A (evidencia o artefacto local no incluido), package `org.motoprint.e2c2a`, SHA-256 `2dd98fc42f711db313f52e23263c6ce5cf60e61be36d11076e84b5875d52b7c5`. Firma de diagnóstico local v2/v3 verificada; clave temporal distinta en cada build, no de producción. Depurable, backup deshabilitado, minSdk 24, targetSdk 28. `android.hardware.usb.host` se declara opcional; no declara `uses-permission`, red ni almacenamiento global. El permiso de dispositivo es temporal y se solicita oficialmente al usuario, no mediante permiso de manifiesto.

Build (evidencia o artefacto local no incluido) compila diagnóstico y módulo físico en salidas separadas y empaqueta solo diagnóstico. Auditoría del DEX (evidencia o artefacto local no incluido) encuentra `openDevice`, `claimInterface`, `releaseInterface`, `requestPermission`, `hasPermission`, y no encuentra `bulkTransfer`, `controlTransfer`, `UsbRequest`, `requestWait`, bridge, backend físico ni bibliotecas nativas. Esta evidencia hace inviable la ruta de transmisión prevista dentro de la APK; es auditoría estática, no demostración exhaustiva de ejecución. Se puede repetir con `python3 experiments/e2c2a/tools/audit-apk.py experiments/e2c2a/artifacts/e2c2a-debug.apk`. La APK no implementa impresión, servidor, mantenimiento ni comandos de impresora.

No hay biblioteca nativa ni ABI específico en esta APK; Kotlin stdlib está en DEX y el backend físico no se empaqueta. Android ofrece la sobrecarga de `bulkTransfer` con offset desde API 18, limita las llamadas mayores de 16.384 bytes antes de Android P, y un timeout de 0 es infinito; aquí se exige positivo ([Android UsbDeviceConnection](https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection)). Los métodos para inspeccionar configuraciones están disponibles desde API 21 ([Android UsbDevice](https://developer.android.com/reference/android/hardware/usb/UsbDevice), [UsbConfiguration](https://developer.android.com/reference/android/hardware/usb/UsbConfiguration)). Se compiló contra SDK 36.1, no contra android.jar API 24, que no está instalado; la APK y el adaptador Android no se ejecutaron en API 24 en esta fase. No se descargó SDK ni modificó NixOS.

## Pruebas y evidencia anterior

Bridge simulado (evidencia o artefacto local no incluido): usa el PRN E1-B real verificado, el controlador sin cambios, `PhysicalUsbTransport` y un doble de `UsbOperations`, nunca `AndroidUsbOperations`. Completa/parcial reproducen los 1.674.316 bytes byte a byte (103/106 llamadas), y liberan y cierran una vez. Prueba identidad, configuración múltiple, interfaz y endpoint incorrectos, permiso ausente, fallo de open y fallo/excepción de claim, timeout/sin progreso, negativo tras parcial, desconexión, cancelación, concurrencia de controladores y del bridge, fallo/exception de release con cierre, truncamiento/hash y no reintento. Suite compartida (evidencia o artefacto local no incluido) y snapshot con PRN (evidencia o artefacto local no incluido) volvieron a pasar, incluidas mutaciones concurrentes del origen y buffers. Cero se trata como falta de progreso y negativo como fallo indeterminado salvo desconexión observable; Android no garantiza distinguir timeout de otras causas por un retorno negativo.

El usuario proporcionó GO de E2-C1.5 en Moto G4: completos/parciales 1.674.316 bytes, 103/106 llamadas, 494/209 ms y heap Java máximo muestreado ≈15,64 MiB. Se registra como evidencia proporcionada; no se obtuvo un informe original nuevo mediante ADB en esta fase. No es pico real ni evidencia de USB físico.

## Flujo ESC/P2: hechos, hipótesis y riesgos

El archivo E1-B recuperado tiene 1.674.316 bytes y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`, idéntico a E0 según [E1-B](E1B-RESULTS.md). El parse existente (evidencia o artefacto local no incluido) de Gutenprint identifica cabecera EJL/1284.4, inicialización, modo `REMOTE1`, raster de varios colores, avance de página y final de trabajo. Esto es observación de los bytes existentes, no autorización para ejecutar mantenimiento ni para añadir comandos. El análisis utiliza un parser del mismo proyecto, no una validación independiente ni prueba de aceptación de Epson L120.

La documentación de Gutenprint describe una secuencia EJL de salida de modo 1284.4 y la inicialización ESC/P2 para ciertos modelos ([guía ESC/P2 de Gutenprint](https://github.com/aosm/gutenprint/blob/master/gutenprint/doc/developer/escp2.xml)); el prefijo de este archivo es consistente con la presencia de esa secuencia. Es una **inferencia**, no evidencia de que la L120 necesite exactamente lo mismo ni de que se pueda omitir cualquier negociación USB específica. No se encontró evidencia suficiente para asegurar envío directo al BULK OUT sin requisitos adicionales de transporte, estado o finalización. No se agregó ni se propone agregar ningún byte. La interpretación del flujo por la L120, color, avance, capacidad de recuperación y necesidad de negociación solo podrán resolverse con evidencia adicional y, en su caso, una prueba física separadamente autorizada.

## Matriz de riesgos

| Riesgo | Evidencia y mitigación | Estado |
|---|---|---|
| Transmisión accidental desde diagnóstico | Backend excluido por build y DEX auditado | Reducido; revisión humana antes de instalar |
| Configuración/alternativa activa desconocida | Rechaza más de una configuración y registra ID; no cambia estado | Pendiente de cotejo con hardware y E2-A |
| Integridad y memoria | Snapshot y hash previos; PRN y mutación probados en fake | Android backend real y comportamiento de memoria en envío físico no probados |
| Bytes aceptados no equivalen a página impresa | Resultado separado; incertidumbre tras fallo | No reintentar; física pendiente |
| Excepciones genéricas clasificadas SOURCE | Detalle se conserva, cleanup en finally | Mejorar diagnóstico y registro físico antes de E2-C2C |
| Protocolo ESC/P2/EJL y estado inicial | Inicio/cierre presentes en flujo; parser mismo proyecto | No se ha demostrado transporte directo ni aceptación |
| Competencia USB / liberación | Claim false, cierre en finally; fake prueba fallos | Competencia real, corte y HAL pendientes |

## E2-C2B propuesto — solo con autorización independiente

1. Revisar hash de APK y fuentes; cotejar identidad de dispositivo, E2-A original si aparece y confirmar que Print Bridge está detenido temporalmente por el usuario, sin modificarlo.
2. Tras autorización separada de E2-C2B, instalar manualmente APK diagnóstica y abrirla. Conectar solo la Epson, pedir permiso mediante Android y confirmar el dispositivo; pulsar una vez abrir/reclamar/liberar/cerrar. No enviar ni preparar trabajo de impresión.
3. Exportar informe con configuración y endpoint, resultados y errores; repetir solo si se autoriza expresamente. **GO de E2-C2B:** configuración única y cotejada, interfaz/endpoint correctos, permiso, apertura, claim, release y cierre confirmados, sin desconexiones ni errores. Cualquier discrepancia es NO-GO. Desconectar y desinstalar manualmente tras conservar informe; borrar exportaciones según decisión del usuario y restaurar Print Bridge si lo desea. Esta prueba no autoriza E2-C2C.

## E2-C2C propuesto — impresión, aún no autorizada

Primero resolver la configuración activa, la política fija de longitud/hash E1-B, almacenamiento de resultados, manejo de excepciones, memoria, consentimiento inequívoco, autenticidad de la variante física, y cuestiones abiertas ESC/P2; revisar de nuevo código, build y riesgos. Preparar una variante física separada con confirmación explícita del usuario, snapshot validado y un único trabajo. Tras autorización independiente, registrar bytes leídos/aceptados, tiempo, estado USB, release/close y observación física de papel/color. Ante desconexión, fallo o cancelación después de la primera llamada, tratar resultado como incierto, detenerse, conservar evidencia y no reintentar automáticamente; decidir recuperación con el usuario sin resets ni mantenimiento supuestos. El éxito USB por sí solo no es impresión confirmada.

## Cambios y reproducibilidad

Se añadieron `experiments/e2c2a/bridge/src/org/motoprint/e2c2a/UsbBridge.kt`, `physical/src/org/motoprint/e2c2a/AndroidUsbOperations.kt`, `diagnostic/AndroidManifest.xml`, `diagnostic/src/org/motoprint/e2c2a/{Diagnostic.kt,MainActivity.kt}`, `tests/BridgeTests.kt`, `tools/{test.sh,build.sh,audit-apk.py}` y `artifacts/e2c2a-debug.apk`, además de este informe y logs (evidencia o artefacto local no incluido). No se modificaron el controlador compartido ni archivos E2 anteriores. La rama `dev` y cambios previos se preservaron; no hubo commits ni cambios Git.

Para reproducir pruebas, configurar `JAVA_HOME`, `KOTLIN_HOME`, `PRN_FILE` a una copia verificada y `TEST_DIR` nuevo, y ejecutar `bash experiments/e2c2a/tools/test.sh`. Para build definir `E2C2A_WORK` nuevo y las variables SDK/JDK/Kotlin/Nix descritas en [E2-C1](E2C1-INFORME.md), y ejecutar `bash experiments/e2c2a/tools/build.sh`. El hash de un rebuild varía por firma local.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
