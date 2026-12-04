# E2-C1 — Transporte ESC/P2: validación simulada

**Resultado: GO para los criterios simulados de E2-C1, sujeto a revisión humana.** No es una validación de impresión física ni autorización para E2-C2. No se instaló ni ejecutó esta APK en Moto G4, ni se abrió o usó una impresora durante esta fase.

## Evidencia previa y alcance

Se revisaron los informes disponibles E0, E1-A, E1-B y E2-B, el código E2-A/E2-B y sus evidencias estáticas. El usuario confirmó E2-A y dos ejecuciones satisfactorias E2-B. En el repositorio no se encontró el diagnóstico exportado E2-A ni un informe de resultado físico E2-B adicional al informe preparatorio; tampoco está el archivo E1-B de 1.674.316 bytes. Se usaron los datos de descriptores y resultados proporcionados por el usuario, sin afirmar que fueron observados de nuevo. Se preservaron los archivos E2-B sin confirmar.

## Diseño

- [Core.kt](../../experiments/e2c1/common/src/org/motoprint/e2c1/Core.kt): `PrintJobSource`, metadatos, `UsbDeviceSelector`, `UsbTransport`, `TransferController`, cancelación y `TransferResult`. El selector exige VID/PID, clase de dispositivo 0 o 7, interfaz 0 alterna 0 Printer 7/1/2 y endpoint 04 BULK con paquete 64. Rechaza coincidencias ambiguas. El controlador procesa una sola operación por proceso, crea una copia privada temporal, verifica tamaño y SHA-256 completos antes de abrir, y la transmite incrementalmente en bloques de hasta 16.384 bytes. Maneja parciales sin reiniciar el trabajo. El resultado contiene bytes confirmados por la API, llamadas, duración, error y marca de incertidumbre física.
- [FakeUsbTransport.kt](../../experiments/e2c1/simulation/src/org/motoprint/e2c1/FakeUsbTransport.kt): simulador determinista con resultados programables y captura exacta de bytes.
- [AndroidUsbTransport.kt](../../experiments/e2c1/physical/src/org/motoprint/e2c1/AndroidUsbTransport.kt): backend físico compilado por separado contra Android SDK; valida dispositivo, interfaz, endpoint y permiso, abre, reclama con `false`, usa `bulkTransfer`, libera y cierra. La ejecución depende del controlador para invocar `close` también si `open` falla después de abrir el dispositivo.
- [MainActivity.kt](../../experiments/e2c1/android/src/org/motoprint/e2c1/MainActivity.kt): interfaz exclusivamente simulada que selecciona un archivo mediante el sistema y verifica los metadatos conocidos de E1-B. No regenera Gutenprint. El simulador conserva en memoria la salida capturada, por lo que esta app no está optimizada para trabajos grandes.

Los conjuntos de fuentes son una barrera de compilación: [build.sh](../../experiments/e2c1/tools/build.sh) compila el backend físico en un directorio independiente y no lo añade a `classes.jar` ni al DEX. La APK no tiene ninguna implementación USB física ni punto de entrada para activarla. El backend compilado por separado no es un APK ni se instala. No se implementaron red, mantenimiento, control USB ni lectura del endpoint IN.

## Validación y auditoría

Pruebas (evidencia o artefacto local no incluido) en JVM: selección y rechazos VID/PID/interfaz/endpoint, permiso, apertura y reclamación fallidas, escrituras completas y parciales, cero sin progreso, valor negativo, desconexión, cancelación, exclusión mutua entre controladores, liberación/cierre, truncado, hash incorrecto y ausencia de reintento completo. El simulador recibió exactamente los 1.674.316 bytes sintéticos de entrada, SHA-256 `3f69b95e996c62a595c9e3b0f16d45a34e45a1ac139d9305f5e18817f92a277e`. Es distinto del archivo E1-B ausente. Una prueba con backend simulado marcado como físico comprueba la marca de resultado incierto cuando falla la primera llamada de escritura.

La auditoría inspecciona los DEX de la APK para identificar símbolos Android USB, `bulkTransfer`, `controlTransfer`, `UsbRequest`, el backend físico y bibliotecas nativas. Véase auditoría estática (evidencia o artefacto local no incluido). Esta inspección y la separación de fuentes son evidencias estáticas, no una prueba dinámica en Android. El manifiesto no declara `uses-permission`; el acceso al archivo seleccionado usa `ACTION_OPEN_DOCUMENT`, sin permiso general de almacenamiento. La APK es depurable, tiene backup deshabilitado, minSdk 24 y targetSdk 28; la firma es una clave temporal local de diagnóstico. No hay permisos de red declarados.

APK: e2c1-debug.apk (evidencia o artefacto local no incluido), SHA-256 `aa2748a36af641c198ff65d65d38d24d070e3aea25518ae2aa76700209b1b64c`. Firma v2/v3 verificada. Dependencias: Android SDK local (android.jar 36.1, build-tools 36/37), Kotlin 2.3.21 y Java 25; sin dependencias de terceros adicionales ni biblioteca Gutenprint en esta APK. El build informó advertencias de acceso nativo de apksigner con Java 25, sin error.

Tiempo y memoria en host: consultar la última ejecución en tests.log (evidencia o artefacto local no incluido). Son tiempo de la suite y dos muestras de heap JVM, no mediciones de pico ni rendimiento del Moto G4. La copia temporal requiere espacio libre al menos equivalente al archivo y se elimina normalmente en `finally`; una terminación abrupta del proceso puede dejarla en caché. La cancelación se observa entre operaciones, no interrumpe una lectura o transferencia bloqueada en curso.

## Reproducibilidad

En este entorno, `JAVA_HOME=${HERRAMIENTA_NIX}/lib/openjdk`, `KOTLIN_HOME=${HERRAMIENTA_NIX}`, `ANDROID_SDK=${HOME}/Android/Sdk`, `NIX_LD=/run/current-system/sw/share/nix-ld/lib/ld.so` y `NIX_LD_LIBRARY_PATH=/run/current-system/sw/share/nix-ld/lib`. Exportar esas variables y ejecutar `E2C1_WORK=${TMPDIR}/<directorio-nuevo> bash experiments/e2c1/tools/build.sh`; el directorio no debe existir. Para pruebas, `TEST_DIR=${TMPDIR}/<directorio-nuevo> bash experiments/e2c1/tools/test.sh`. Auditar con `python3 experiments/e2c1/tools/audit-apk.py <apk>`. La clave se genera de nuevo y el hash variará entre compilaciones.

## Límites y preparación del flujo

No hay evidencia suficiente de que el flujo Gutenprint E1-B requiera o no preparación adicional antes de enviarlo directamente al endpoint BULK OUT. La coincidencia con E0 y el análisis ESC/P2 demuestran generación consistente, no aceptación física, necesidad de inicialización ni finalización. No se añadieron comandos por suposición. `bulkTransfer` de Android puede devolver valores negativos por varias causas y no permite distinguir de forma fiable timeout, error y desconexión; cero se trata como falta de progreso y negativo como error indeterminado salvo desconexión observable. No hay reintento automático. Una llamada física fallida podría haber entregado bytes aunque no los contabilice: cualquier fallo después de iniciar una llamada se marca como resultado físico incierto. Una transferencia completa solo demuestra bytes aceptados por la API, no que la impresora haya impreso correctamente.

## Plan propuesto E2-C2 — requiere revisión y autorización separadas

1. Recuperar el archivo E1-B original, verificar tamaño y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`; cotejar diagnósticos E2-A/E2-B y confirmar interfaz, endpoint y permisos. Investigar la preparación ESC/P2 pendiente y decidir explícitamente si existe evidencia suficiente para continuar.
2. Revisar y probar el backend físico en una variante independiente, con integración y auditoría propias, UI que requiera acción explícita, confirmación del trabajo y registro exportable. No convertir esta APK de simulación en física. Comprobar estado, alimentación, papel y tinta; detener temporalmente Print Bridge sin modificarlo. Tener medios para detener el trabajo y documentar la recuperación.
3. Solo tras autorización específica para la variante y prueba, validar identidad, permiso y selección; registrar hora, tamaño/hash, progresión, resultado, liberación y cierre. Realizar un único envío controlado del patrón de color, sin reintento automático. No usar `force=true`, comandos de control, mantenimiento ni otros dispositivos.
4. Ante fallo, cancelación o desconexión después de iniciar envío, considerar salida física incierta; detenerse y no reenviar. Registrar lo sucedido y evaluar con el usuario el estado de papel, cola e impresora antes de cualquier recuperación. Desconectar OTG solo según el procedimiento acordado; no proponer secuencias de reset o mantenimiento sin evidencia y autorización.
5. Evaluar salida visual, colores, páginas, métricas y logs; documentar el resultado, limpiar la app experimental y sus archivos temporales/exportaciones según corresponda y restaurar Print Bridge a elección del usuario. Cualquier discrepancia, fuga, error de liberación, bytes faltantes o resultado incierto es NO-GO y exige investigación.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
