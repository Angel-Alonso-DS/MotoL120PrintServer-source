# E1-A — Viabilidad del NDK para Gutenprint

Fecha: 2026-11-23. Referencias leídas: [auditoría](gutenprint-epson-l120-v0.1.md) y [resultados E0](e0-gutenprint-l120-resultado.md). Evidencia y procedimiento de esta prueba: [E1A-RESULTS](E1A-RESULTS.md); inventario: [E1A-DEPENDENCIES](E1A-DEPENDENCIES.md).

## Decisión: GO para revisión de E1-B

Gutenprint 5.3.5 se compiló para **ARMv7 de 32 bits, Android API 24**, con NDK r30. El núcleo se construyó desde un árbol limpio y el build general terminó después de sustituir la generación auxiliar XML por una herramienta compilada para el host. La biblioteca resultante contiene los módulos ESC/P2 y de color, tiene dependencias dinámicas públicas de Android y sus 62 importaciones fuertes, con sus versiones, aparecen en los stubs públicos del NDK para API 24. Esto es una inspección estática: no se ha cargado ni ejecutado en Android, y el registro efectivo de `escp2-l120` y el acceso a XML siguen sin verificarse en ese sistema.

La ABI `armeabi-v7a` es candidata: no se inspeccionó el Moto G4 Plus concreto. El ELF indica ARMv7 y NEON; hay que confirmar que el sistema y procesador del dispositivo real aceptan esa ABI y esas instrucciones. El GO autoriza **revisar una propuesta** de E1-B; no implica que ya esté aprobada su ejecución, una aplicación, USB ni impresión física.

## Qué se comprobó y qué falta

- `--with-modules=static` integra el controlador ESC/P2 y el módulo de color en `libgutenprint`; no significa que el resultado compartido se enlace estáticamente con Bionic. El binario exporta `print_escp2_LTX_stp_module_data`, `color_traditional_LTX_stp_module_data`, `stp_init`, `stp_get_printer_by_driver` y `stp_print`. Su presencia no prueba registro ni ejecución.
- `src/main/print-util.c` inicializa XML y módulos en `stp_init`. `src/main/path.c` usa `STP_DATA_PATH` si está definida; de otro modo usa una ruta compilada. El experimento compiló una ruta temporal del host en el ELF; no es una ruta válida de aplicación Android. El conjunto XML coherente debe distribuirse y hacerse accesible antes de inicializar.
- El `make` general sin adaptación intentó ejecutar `extract-strings` compilado para ARM en el host y falló. Se generó el encabezado auxiliar con el generador x86_64 de 5.3.5 de E0 y se reanudó correctamente; esto es un paso de build, no un parche del código ni un recurso de ejecución. Para reproducción autónoma, hay que reconstruir también esa herramienta de host como documenta E0. El build del núcleo por separado no la necesita.
- Clang emitió 55 advertencias de alineación (`-Wcast-align`), una de indentación y tres de funciones no usadas. No se han demostrado fallos, pero los casts de alineación de datos, en particular en conversión de color, merecen revisión y prueba en ARM antes de confiar en el comportamiento; el ELF por sí solo no las resuelve.
- La comprobación de los stubs evalúa nombres y versiones de símbolos públicos del NDK, no la carga real, parámetros, semántica, asignaciones, estabilidad ni rendimiento en el teléfono.

## Diseño propuesto para E1-B, sin implementación

Un adaptador JNI mínimo podría ofrecer una operación de diagnóstico que acepte dimensiones, formato y buffer RGB de 8 bits, opciones explícitas y una ruta o descriptor de archivo privado. Debe devolver un código estructurado, diagnóstico, bytes escritos y tiempos; no devolver un flujo binario completo a Java si puede transmitirse a archivo por callback. Gestionar tamaño, overflow, cancelación, errores de escritura parcial y liberación de `stp_vars_t`/buffers. Evitar múltiples inicializaciones simultáneas y documentar que el entorno de proceso es global.

1. Preparar una copia versionada de los XML bajo `filesDir`, conservar rutas relativas y verificarlas mediante un manifiesto. Fijar `STP_DATA_PATH` a esa ruta **antes de la primera** llamada a `stp_init`, o añadir después una API explícita que evite modificar el entorno global. La mera presencia de archivos dentro de `assets` no crea rutas POSIX. Verificar que la lectura y la inicialización se hagan una sola vez con sincronización.
2. Llamar `stp_init`, comprobar su resultado y localizar `escp2-l120` con `stp_get_printer_by_driver`; devolver un error identificable si faltan datos o driver. Establecer y verificar las opciones realmente admitidas.
3. Suministrar filas RGB mediante `stp_image_t`, usar `stp_set_outfunc` para guardar en un archivo privado temporal y capturar mensajes de error; finalizar el trabajo y cerrar/renombrar solo tras éxito. Documentar dimensiones, canales, profundidad y opciones efectivas. Comparar datos y estructura con E0 cuando el patrón y los parámetros sean equivalentes, sin exigir que un hash idéntico en distintas arquitecturas esté garantizado.
4. Medir tiempo, bytes y memoria; hacer una prueba mínima de carga, registro, generación y repetición en Android 7/API 24 y ABI real. Toda ejecución en el dispositivo requiere revisión y autorización para E1-B.

| Integración futura | Ventajas | Requisitos y límites |
|---|---|---|
| `libgutenprint.so` + adaptador JNI separado | Facilita aislar la biblioteca y revisar sus importaciones; permite sustituirla como unidad. | Empaquetar ambas `.so` bajo `lib/armeabi-v7a/`, respetar SONAME y orden de carga; comprobar linker Android, versión, símbolos y XML. |
| `libgutenprint.a` dentro del `.so` JNI | Menos bibliotecas compartidas que empaquetar y ruta de carga más simple. | Comprobar que los objetos estáticos sean PIC para el enlace final y que el enlazador no descarte registro/módulos; inspeccionar símbolos finales y dependencias. El `.a` de E1-A no demuestra por sí solo que ese enlace funcione. |

En ambos casos es necesario preparar fuente correspondiente y cumplir las licencias de Gutenprint y cualquier componente redistribuido; la elección entre enlace estático y compartido no elimina por sí sola las obligaciones GPL. No se ha tomado una decisión legal ni de distribución. No se ha creado JNI, APK ni código Kotlin.

Fuentes de referencia: [NDK r30](https://developer.android.com/ndk/downloads/), [compilación cruzada con otros sistemas](https://developer.android.com/ndk/guides/other_build_systems), [ABI Android](https://developer.android.com/ndk/guides/abis) y [guía de Gutenprint](https://gimp-print.sourceforge.io/gutenprint-developer-manual.pdf).
