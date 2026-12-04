# Auditoría de Gutenprint para Epson L120 — V0.1

Fecha de consulta: 2026-11-23. Alcance: investigación; no se ha implementado el servidor, compilado Gutenprint, generado un flujo ni comunicado con la impresora. El repositorio de trabajo existe y está autorizado para este documento. Print Bridge permanece como respaldo.

## Decisión

**REQUIERE EXPERIMENTO.** Gutenprint 5.3.5 identifica la Epson L120 mediante `escp2-l120`; su biblioteca C puede generar datos de impresión sin ejecutar CUPS. Esto justifica estudiar un generador nativo independiente, pero no demuestra que el flujo sea correcto en esta impresora, que compile o funcione en Android 7, ni que el conjunto USB OTG funcione sin root. No hay GO para implementación o distribución todavía.

La propuesta es probar primero, tras revisión humana, la generación a archivo en NixOS, después un port mínimo para API 24 que produzca el mismo tipo de salida, y finalmente —solo con autorización específica posterior— evaluar transporte y calidad física. No ejecutar el último paso en esta fase.

## Evidencia y alcance

- **Comprobado en fuentes:** el proyecto oficial [Gutenprint](https://gimp-print.sourceforge.io/) publica la versión **5.3.5**, anunciada el 12 de marzo de 2025; el [repositorio oficial](https://sourceforge.net/p/gimp-print/source/ci/master/tree/) y las [descargas de 5.3.5](https://sourceforge.net/projects/gimp-print/files/gutenprint-5.3/5.3.5/) están en SourceForge. El árbol `master` cambia: para reproducibilidad se fija el tarball 5.3.5, no la punta de la rama.
- **Comprobado en el código publicado:** `src/xml/printers/escp2.xml` incluye `driver="escp2-l120"`, `model="80"` y `parameters="cx3500_params"`. La [lista oficial de impresoras 5.3.5](https://gimp-print.sourceforge.io/p_Supported_Printers.php) incluye la L120 y advierte que muchos controladores están en desarrollo y no necesariamente cuentan con especificaciones completas. Para consultar la línea concreta de esta versión se utilizó también una [copia navegable del tarball](https://fossies.org/linux/misc/gutenprint-5.3.5.tar.xz/gutenprint-5.3.5/src/xml/printers/escp2.xml).
- **Afirmación de tercero:** un [reporte abierto #763](https://sourceforge.net/p/gimp-print/bugs/763/) describe texto duplicado horizontalmente en una L120 con 5.3.5 en calidad Standard y, en menor medida, High; indica que Best se veía bien. Es un caso reportado, no una medición propia ni una conclusión sobre todas las unidades.
- **Hipótesis:** el flujo generado para `escp2-l120` podría servir para color en la unidad objetivo y una biblioteca NDK podría producirlo. Deben verificarse por separado generación, compatibilidad binaria, transporte y calidad.

## Archivos y API

En 5.3.5 la entrada L120 selecciona la familia ESC/P2, el modelo **80** y el conjunto de parámetros `cx3500_params`; el 80 no significa que la impresora se llame modelo 80. La implementación y datos están repartidos entre:

| Ruta en el tarball | Función |
|---|---|
| `src/xml/printers/escp2.xml` | Registro del modelo, familia y parámetros. |
| `src/xml/escp2/model/model_80.xml` | Capacidades y ajustes del modelo, incluidas resoluciones y nombres de canales negro, cian, magenta y amarillo. Véase el [archivo publicado](https://fossies.org/linux/gutenprint/src/xml/escp2/model/model_80.xml). |
| `src/xml/escp2/` | Datos compartidos de tintas, medios, modelos y otros parámetros; deben seguirse las referencias efectivas, no copiar únicamente el XML de L120. |
| `src/main/print-escp2.c`, `include/gutenprint/` | Controlador de familia y API pública. |
| `src/testpattern/` | Ejemplo ejecutable de integración y generación de patrones. |

La [guía oficial de desarrollo](https://gimp-print.sourceforge.io/gutenprint-developer-manual.pdf) identifica `libgutenprint` como biblioteca utilizable por aplicaciones y recomienda los encabezados y `testpattern` como referencia. La secuencia conceptual es inicializar `stp_init`, localizar el dispositivo con `stp_get_printer_by_driver`, preparar `stp_vars_t` con `stp_set_printer_defaults` y parámetros admitidos, suministrar un `stp_image_t` con callbacks de filas y dirigir bytes mediante `stp_set_outfunc`/datos de salida; validar opciones y ejecutar `stp_print`, atendiendo errores y ciclo de trabajo/página según los headers de la versión. `testpattern` muestra el uso real; no se presenta aquí como API ya portada.

La entrada de la biblioteca es **raster proporcionado por la aplicación** (por ejemplo filas RGB de 8 bits, con dimensiones y formato explícitos), no un lector universal de PDF, JPEG o PNG. Un decodificador de imágenes o rasterizador PDF sería otra dependencia si se admiten esos formatos. Gutenprint realiza conversión de color, tramado y generación de comandos de dispositivo. El filtro CUPS consume raster de CUPS, pero es una integración opcional; la biblioteca y `testpattern` permiten una ruta propia sin daemon CUPS. Un archivo de salida no es PDF ni una imagen previsualizable común.

## Inventario y matriz de compatibilidad

| Componente | Papel y dependencia | Situación API 24 |
|---|---|---|
| `libgutenprint` C, controlador ESC/P2 y motor de color/tramado | Núcleo necesario; compilar las partes requeridas y verificar símbolos/transitivas reales. | **Por probar** con Bionic/NDK; binarios GNU/Linux de NixOS no son binarios Android. |
| XML de Gutenprint 5.3, incluyendo impresoras, modelo y recursos referenciados | Datos de ejecución necesarios para selección y configuración. Empaquetar conjunto coherente con la biblioteca y resolver su ruta legible por la app. | **Por probar**: assets no son rutas POSIX normales; extraer a almacenamiento privado o adaptar acceso. No asumir que basta `model_80.xml`. |
| Módulos de controladores y color | El empaquetado habitual puede cargar módulos dinámicamente. El [manual oficial](https://gimp-print.sourceforge.io/gutenprint-users-manual.pdf) documenta modalidad estática; verificar que registre realmente ESC/P2 y color en la compilación elegida. | **Por probar** registro estático o empaquetado/carga de `.so` para Android; rutas, linker y dependencias cambian. |
| libc/Bionic, `libm`, carga dinámica y soporte XML | Dependencias del sistema y de la configuración concreta. Inspeccionar `config.log`, enlace y ELF; no dar por sentado que el parser XML sea una dependencia externa: Gutenprint incluye código XML y la dependencia efectiva depende del build. | **Por auditar** símbolos y disponibilidad API 24; bibliotecas Linux de host, glibc, rutas FHS y ejecutables de host no son utilizables directamente. |
| CUPS, filtros, PPD, GIMP, GTK | Integraciones opcionales para el flujo propuesto; no se requiere `cupsd` para llamar a la biblioteca. | **Excluir** del primer port; habilitarlas traería dependencias adicionales. |
| JPEG/PNG/PDF, gestión ICC | Solo si se decide aceptar esos formatos o perfiles; no hacen falta para un raster RGB sintético. | **Por elegir y compilar** para la ABI/API objetivo si se usan. |
| Puente JNI y app anfitriona | Necesarios en una futura integración Android, no en la prueba de escritorio. | **Por implementar y probar más adelante**: ciclo de vida, memoria, errores y almacenamiento. |
| USB Host de Android | Transporte separado del generador; enumeración, permisos y endpoints. | [Android exige permiso de usuario](https://developer.android.com/develop/connectivity/usb/host) y soporte host; la interfaz y el endpoint de esta unidad aún no están verificados. Sin root es una posibilidad, no un resultado demostrado. |

**ABI.** El primer objetivo candidato es `armeabi-v7a` (ARM de 32 bits); confirmar en el teléfono con `adb shell getprop ro.product.cpu.abilist` y `adb shell getprop ro.build.version.sdk`. No se ha verificado la ABI del dispositivo específico. Elegir `arm64-v8a` únicamente si la lista real y el sistema lo permiten. La [documentación NDK de ABI](https://developer.android.com/ndk/guides/abis) define las ABI y sus requisitos.

Para un experimento posterior, fijar una versión concreta de NDK cuyo soporte incluya API 24; registrar versión, host y flags. Android documenta [compilación cruzada Autoconf](https://developer.android.com/ndk/guides/other_build_systems): para ARM32, `CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang --target=armv7a-linux-androideabi24"`, `AR=.../llvm-ar`, `RANLIB=.../llvm-ranlib`, y `./configure --host=armv7a-linux-androideabi` con herramientas del mismo NDK. Es un punto de partida, no una receta de compilación validada: separar generadores ejecutables del host de objetos del destino, revisar pruebas Autoconf, `config.log`, registro estático, XML, símbolos ausentes y bibliotecas transitivas. Comprobar con `llvm-readelf -h -d` arquitectura y `NEEDED`, y cargar/ejecutar en API 24 real. Medir RAM, tiempo y almacenamiento para páginas reales; la compilación sola no demuestra funcionamiento.

## Licencias

La [guía oficial](https://gimp-print.sourceforge.io/gutenprint-developer-manual.pdf) identifica el código de Gutenprint bajo GPL versión 2 o posterior; revisar los avisos por archivo y componentes concretos del tarball antes de redistribuir. Al distribuir una aplicación que enlace o integre la biblioteca, preparar el código fuente correspondiente de la obra distribuida, modificaciones y scripts necesarios según la opción GPL aplicable; conservar avisos y copyright, incluir licencia y cumplir las condiciones de entrega del código. La arquitectura de enlace y la distribución requieren revisión legal; usar una biblioteca compartida o JNI no elimina automáticamente estas obligaciones. El uso privado y la distribución son escenarios distintos. Documentación y recursos adicionales pueden tener licencias distintas: inventariarlos individualmente. No se ha aprobado un modelo de distribución.

| Alternativa | Evidencia y límites | Licencia declarada |
|---|---|---|
| [OpenPage](https://github.com/swe-kristian/OpenPage) | Sus autores declaran Android 8/API 26 mínimo y ESC/P-R como best effort; no establecen soporte para L120/API 24/color. Su código puede servir de referencia para USB, sujeto a análisis. API 26 excede el objetivo. | [MIT](https://github.com/swe-kristian/OpenPage/blob/main/LICENSE); conservar licencia y avisos; revisar fuentes, fuentes tipográficas y terceros incluidos. |
| [DodoPress](https://github.com/killindodo/DodoPress) | Sus autores enumeran otras Epson ESC/P-R, no L120 verificada; describen semitonos bitonales y compilación de bibliotecas nativas `arm64-v8a`. No se ha demostrado compatibilidad API 24 ni color L120; semitonos bitonales por sí solos no prueban ausencia de color multicanal. Build SDK no equivale a minSdk. | [Apache 2.0](https://github.com/killindodo/DodoPress/blob/master/LICENSE): incluir licencia y avisos aplicables, marcar cambios y trasladar NOTICE si existe. Revisar dependencias. |

Estas descripciones son afirmaciones de los proyectos, no pruebas independientes en el teléfono o impresora. Ninguna alternativa desplaza a Gutenprint con la evidencia disponible.

## Experimento mínimo propuesto: NixOS, archivo local y color

**Estado: no ejecutado.** En el entorno auditado hay NixOS 26.05 x86_64 y Nix 2.34.8; `testpattern` no está en PATH. La receta fija el tarball y comprueba su SHA-256; fijar además la revisión completa de nixpkgs mediante un `flake.lock` o un canal archivado y registrar su hash antes de declarar el entorno reproducible. La huella siguiente es publicada por una [copia del archivo](https://fossies.org/linux/misc/gutenprint-5.3.5.tar.xz/fp_index_ax.html), no una firma del autor: contrastarla con una fuente oficial autenticada si está disponible. No se requiere impresora, CUPS, root ni instalación global.

En un directorio temporal de trabajo, con una revisión de nixpkgs fijada y disponible:

```sh
nix-shell -p gcc gnumake pkg-config curl xz libtool --run 'bash'
curl -fL -o gutenprint-5.3.5.tar.xz 'https://downloads.sourceforge.net/project/gimp-print/gutenprint-5.3/5.3.5/gutenprint-5.3.5.tar.xz'
printf '%s  %s\n' 'f5a9f47de28530b1ae2069cfbc647a9a641baeeabe809bb0ef2b3ec5b9668d70' gutenprint-5.3.5.tar.xz | sha256sum -c -
tar -xf gutenprint-5.3.5.tar.xz
cd gutenprint-5.3.5
./configure --help | grep -E 'cups|gimp|modules|testpattern'
./configure --prefix="$PWD/stage" --without-cups --with-modules=static --enable-testpattern
make -j2
make install
```

El comando de configuración es una **propuesta no verificada**: comprobar en `configure --help` que las opciones existan y en `config.log`/resumen que no haya CUPS ni GIMP; desactivar expresamente GIMP con la opción que muestre esa versión si se detecta. Registrar además versiones reales de herramientas y dependencias. No continuar si la compilación falla; conservar el diagnóstico.

Crear un patrón a partir del ejemplo distribuido, eliminando las opciones del modelo original y reteniendo las bandas del ejemplo, con valores predeterminados para L120:

```sh
sed -e 's/^printer escp2-870;/printer escp2-l120;/' \
    -e '/^parameter Resolution /d' -e '/^parameter InputSlot /d' \
    -e '/^parameter MediaType /d' -e '/^parameter InkType /d' \
    src/testpattern/testpattern.sample > l120.pattern
"$PWD/stage/bin/testpattern" < l120.pattern > l120-color.prn 2> l120-testpattern.log
 test -s l120-color.prn
sha256sum l120.pattern l120-color.prn
wc -c l120-color.prn
od -An -tx1 -N64 l120-color.prn
```

El ejemplo upstream especifica `mode RGB 8` y bandas C/M/Y; el resultado busca un **flujo generado desde un patrón a color**, no una prueba visual. Validar que el programa termine con estado 0, sin errores de parámetros o datos, que reconozca `escp2-l120`, y que el archivo no esté vacío. Guardar `config.log`, resumen de configuración, log, tamaño y hashes; repetir en el mismo entorno y comparar. Un prefijo ESC o un hash estable no demuestra que el flujo sea correcto ni que las cuatro tintas funcionen. Si los valores predeterminados u opciones del ejemplo fallan, consultar `printer_options`/headers y registrar el ajuste, sin atribuir éxito a esta receta. No enviar el `.prn` a ningún dispositivo.

## Criterios y riesgos

- **GO para una etapa posterior**, sujeto a revisión humana: (1) generar repetidamente un flujo a color no vacío para L120 con parámetros válidos y evidencia registrada; (2) compilar el núcleo y sus recursos para ABI real/API 24, cargarlo y generar desde RGB en el teléfono sin root; (3) medir tiempo, memoria y tamaño frente a límites acordados; (4) verificar permisos y acceso USB en el equipo objetivo; (5) tras autorización separada para imprimir, obtener páginas de color legibles y calidad aceptable en condiciones registradas; (6) aceptar las obligaciones de licencias para la distribución prevista. Las etapas 4–5 no están autorizadas para ejecución aquí.
- **NO-GO:** fallo reproducible sin solución viable al generar o cargar el núcleo en API/ABI real; imposibilidad de acceder al transporte sin root en el dispositivo; salida física inaceptable en todos los modos acordados; consumo fuera de límites acordados; o imposibilidad de cumplir las licencias del modelo de distribución. No se ha demostrado ninguno de estos bloqueos definitivos.
- **REQUIERE EXPERIMENTO:** situación actual. Faltan generación local, port, inspección de ABI y USB, rendimiento, prueba física y decisión de licencia. El reporte #763 eleva el riesgo de calidad y hace necesario comparar modos cuando exista autorización.

La generación a archivo puede reducir incertidumbre técnica sin afectar el respaldo. La aprobación de esta auditoría debe preceder cualquier implementación; la prueba física requiere además autorización explícita porque queda fuera de las restricciones de esta fase.
