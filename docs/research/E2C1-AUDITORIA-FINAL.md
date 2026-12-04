# Auditoría E2-C1 y preparación E2-C2

Estado: revisión estática y simulaciones host realizadas. No se instaló ni ejecutó la APK en el Moto G4, no se utilizó ADB y no se abrieron dispositivos USB ni se realizaron transferencias físicas. E2-C2 no está autorizada. La presente evaluación no valida el comportamiento Android USB ni la aceptación del flujo por la impresora.

## Estado y evidencia

Rama `dev`; los artefactos E2-B y E2-C1 ya estaban sin confirmar y se conservaron. Se revisaron código, scripts, manifiesto, informes, pruebas y registros, incluyendo el DEX y la firma registrados en las evidencias. La APK de simulación existente tiene SHA-256 `aa2748a36af641c198ff65d65d38d24d070e3aea25518ae2aa76700209b1b64c`. El build compila el backend Android físico en un directorio distinto y solo empaqueta common, simulation y la interfaz. La búsqueda en DEX no encontró la implementación física, símbolos Android USB ni bibliotecas nativas; el manifiesto no declara permisos. Esto es una auditoría estática, no ejecución dinámica Android.

El diagnóstico E2-A original exportado no está en el repositorio. Como evidencia proporcionada por el usuario, pendiente de cotejo con el archivo original: VID `04B8`, PID `005E`, interfaz 0, clase `07`, subclase `01`, protocolo `02`, BULK IN `83`, BULK OUT `04` y tamaño máximo de paquete 64. Estos valores no son una copia ni una transcripción del archivo original. Tampoco se encontró en el repositorio un informe adicional de ejecución física E2-B; se considera su GO una afirmación proporcionada por el usuario.

## Flujo real E1-B y simulación

Se encontró `${TMPDIR}/e1b-evidence.GsYPaf/e1b-1.prn`, previamente recuperado según el informe E1-B. Se conservó una copia independiente en `${TMPDIR}/e1b-prn-review.pmYEoS/e1b-1.prn`: 1.674.316 bytes, SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`. `/tmp` puede limpiarse; conservar el archivo en otro lugar antes de depender de él. El original no se modificó.

El controlador común y `FakeUsbTransport` procesaron la copia real con escritura completa y con parciales programadas. En ambos casos los bytes recibidos coincidieron byte a byte con la entrada, se verificaron tamaño y SHA-256, y se observó una liberación y un cierre simulados. Registro (evidencia o artefacto local no incluido); [prueba](../../experiments/e2c1/tests/RealFileTest.kt); [script reproducible](../../experiments/e2c1/tools/test-real.sh). Estas pruebas no implican transmisión a hardware. Las pruebas anteriores también cubren errores simulados, cancelación y concurrencia; sus tiempos y muestras de heap describen solo la JVM host.

Para reproducir: con `JAVA_HOME` y `KOTLIN_HOME` configurados según [el informe E2-C1](E2C1-INFORME.md), ejecutar `PRN_FILE=${TMPDIR}/e1b-prn-review.pmYEoS/e1b-1.prn TEST_DIR=${TMPDIR}/<directorio-nuevo> bash experiments/e2c1/tools/test-real.sh`. El directorio de prueba no debe existir. La prueba falla si no coinciden longitud, hash o contenido.

## Diferencias y pendientes antes de E2-C2

El fake captura bytes en memoria, simula permisos y reclamación, y devuelve resultados programados; no reproduce USB Host API, controlador, tiempos, alimentación, ni comportamiento de la Epson. El backend físico usa `UsbManager`, `openDevice`, `claimInterface(..., false)` y `bulkTransfer`; se compiló, pero no se ha ejecutado. Su limpieza depende de que el controlador invoque `close` tras una apertura parcial, y este lo hace mediante `finally`. El bloqueo de concurrencia pertenece al controlador y solo cubre el proceso; cualquier integración física futura debe impedir el acceso directo paralelo al backend.

La verificación de tamaño y hash ocurre antes de abrir, sobre un snapshot. Durante la lectura posterior el controlador trata EOF como final exitoso sin volver a comprobar que los bytes enviados sean iguales a la longitud validada; si el snapshot se trunca o altera después de la validación, puede reportar éxito incorrectamente. Debe corregirse y probarse antes de usar el backend físico. También debe comprobarse el manejo de excepciones Android y limpieza en la integración física: las excepciones genéricas se clasifican actualmente como `SOURCE`, aunque procedan del transporte o de progreso. Una llamada física negativa puede haber entregado bytes: el resultado marca incertidumbre después de iniciar una llamada, y no debe reintentarse automáticamente.

El archivo conserva evidencia de generación idéntica a E0, pero no existe evidencia suficiente de que requiera o no preparación adicional antes de enviarse directamente al endpoint. No se agregaron comandos supuestos. El plan de [E2-C2](E2C1-INFORME.md) requiere resolver estos puntos, revisar por separado la variante física, obtener autorización explícita y disponer de un procedimiento de recuperación antes de cualquier envío. Una transferencia completa por API no acredita impresión correcta.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
