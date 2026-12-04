# E1-A — Resultados experimentales

Fecha: 2026-11-23. [Viabilidad y propuesta E1-B](E1A-NDK-FEASIBILITY.md) · [Dependencias](E1A-DEPENDENCIES.md) · [Auditoría inicial](gutenprint-epson-l120-v0.1.md) · [E0](e0-gutenprint-l120-resultado.md).

**Decisión: GO para revisión de E1-B**, limitada a compilación e inspección estática. Se construyeron `libgutenprint.so` y `libgutenprint.a` para ARMv7/API 24; no se ejecutó código en Android ni se probó USB. La ABI real del teléfono, la carga, los XML y la generación en Android permanecen pendientes.

## Estado inicial y aislamiento

| Aspecto | Medición o condición |
|---|---|
| Host | NixOS 26.05.20260807.ee48b14, Linux 6.18.43, x86_64; Nix 2.34.8. |
| Nixpkgs | `<NIX_DEPENDENCIA>`, revisión `ee48b147c18c7de1e6ec97dc74792be42724bed1`, NAR E0 `0qv59f9j7k90ca1c8yvhl7ysjsw6xafigpa6ibafxmxf5pmv5l1d`. La ruta y NAR fijan esta copia local; una exportación Git con la misma revisión puede tener distinta metadata. |
| Herramientas | En `nix-shell --pure`: GCC host 15.2.0, Make 4.4.1, pkg-config 0.29.2 y Perl/xz/stdenv del nixpkgs fijado. El tarball ya incluye scripts generados; Autoconf y Automake no estaban en PATH y no se invocaron ni se midieron sus versiones. |
| SDK/NDK inicial | No se encontró en PATH ni en rutas habituales `/opt/android-sdk`, `/opt/android-ndk`, `~/Android/Sdk/ndk*`, `/usr/lib/android-sdk/ndk`. Esto no prueba ausencia en toda la máquina. No se utilizó ADB. |
| Repo | Rama `main`; `git status --short`: `?? docs/` antes de este experimento. Los documentos E0 ya existían. No se hicieron operaciones Git de escritura. |
| Área experimental | `<RUTA_TEMPORAL_LOCAL>`, creado con `mktemp -d <RUTA_TEMPORAL_LOCAL>`. El ZIP NDK, fuentes, objetos y bibliotecas permanecen allí mientras exista; no se copiaron binarios grandes al repo. No se usó root/sudo, `/etc/nixos`, perfiles ni dispositivos. El store Nix compartido puede recibir dependencias y no equivale a instalación de perfil. |

## Fijación e integridad

1. Se leyó el SHA-256 del tarball de E0 con `sha256sum <RUTA_TEMPORAL_LOCAL>`: exit 0, `f5a9f47de28530b1ae2069cfbc647a9a641baeeabe809bb0ef2b3ec5b9668d70`. Se extrajo con `tar -xf ...` en dos árboles separados. El hash coincide con E0; E0 explica que su referencia no es firma autenticada de upstream.
2. Descarga de `https://dl.google.com/android/repository/android-ndk-r30-linux.zip`: la primera petición sandbox falló con exit 6 por DNS; la repetición autorizada terminó con exit 0. Tamaño publicado: 738.633.529 bytes. `sha1sum` coincidió con `5107f898313790e449e87eee2183d9a20602dee9` publicado por [Android](https://developer.android.com/ndk/downloads/). SHA-256 calculado `753611f410d002cfcd3f3dc2ef49aad532089d3180b436c060a90bf0fcb64df2`. SHA-1 es la referencia que publica la tabla oficial; el SHA-256 se registró como identidad adicional, no como verificación independiente.
3. Se extrajo el ZIP verificado con Python `zipfile`, preservando modos Unix y 39 enlaces simbólicos, con comprobación de rutas. La extracción original fue una invocación `python3 -c`; para repetirla se incluye [extract-ndk.py](e1a/extract-ndk.py), que usa la misma técnica y exige crear un directorio nuevo. Este script guardado no se empleó para la extracción original; una prueba sintética confirmó que conserva un archivo ejecutable y un enlace simbólico, pero no se repitió la extracción completa con él. El NDK r30 observado tenía revisión `30.0.16248370`; en su metadata de plataforma figuraban API mínima 21, máxima 37 y alias N=24. Esos archivos del SDK no se redistribuyen aquí. Existe sysroot `arm-linux-androideabi/24`. Clang host informa Android clang 21.0.0, `r574158c`. Estas comprobaciones no acreditan soporte específico de Gutenprint en Android.

## Configuración y comandos

Los [scripts de compilación](e1a/cross-build.sh), [generación XML de host](e1a/generate-host-xml.sh) e [inspección ELF](e1a/audit-elf.py) son reproducibles y no deben invocarse sobre un dispositivo. Usan `armv7a-linux-androideabi24` para Clang, `--host=arm-linux-androideabi`, `--build=x86_64-pc-linux-gnu`, y `llvm-ar`, `llvm-ranlib`, `llvm-strip`, `llvm-nm` del NDK. `PKG_CONFIG_LIBDIR` apunta a un directorio vacío para evitar dependencias host accidentales. `configure` desactiva CUPS, GIMP, GTK/UI, escputil, pruebas, testpattern, muestras, NLS, documentación y readline; activa `--with-modules=static`.

Como preparación alternativa en una máquina limpia, tras comprobar los hashes indicados: `python3 docs/research/e1a/extract-ndk.py /ruta/android-ndk-r30-linux.zip <RUTA_TEMPORAL_LOCAL>`; el NDK quedará en `<RUTA_TEMPORAL_LOCAL>`. Esta extracción alternativa conserva el ZIP y no utiliza perfiles Nix. Seleccionar un `E1A_WORK` nuevo, extraer allí el tarball Gutenprint y sustituir las rutas absolutas de las órdenes siguientes por las rutas reales.

El script configura `NIX_LD` con el cargador del stdenv y `NIX_LD_LIBRARY_PATH` con libstdc++ host y zlib host para ejecutar herramientas LLVM descargadas. Esas rutas no son dependencias del target. Las órdenes reales (las redirecciones de logs se han abreviado aquí; se conservan los archivos completos) fueron:

```sh
# Primer intento, antes de añadir E1A_HOST_ZLIB al script:
nix-shell -I nixpkgs=<NIX_DEPENDENCIA> \
  -p gcc gnumake pkg-config perl xz --pure --run \
  'E1A_WORK=<RUTA_TEMPORAL_LOCAL> ANDROID_NDK=<RUTA_TEMPORAL_LOCAL> bash <RUTA_LOCAL>

# Segundo intento, con zlib host y script corregido:
nix-shell -I nixpkgs=<NIX_DEPENDENCIA> \
  -p gcc gnumake pkg-config perl xz zlib --pure --run \
  'E1A_WORK=<RUTA_TEMPORAL_LOCAL> ANDROID_NDK=<RUTA_TEMPORAL_LOCAL> E1A_HOST_ZLIB=<NIX_DEPENDENCIA> bash <RUTA_LOCAL>
```

Para reproducir la biblioteca desde un árbol limpio se extrajo el mismo tarball bajo `<RUTA_TEMPORAL_LOCAL>`, se repitió la segunda orden cambiando `E1A_WORK` a ese directorio y añadiendo `E1A_LIBRARY_ONLY=1`. Así `configure` se ejecuta de nuevo y se invoca exclusivamente `make -C src/main -j2 V=1`. Resultado exit 0 en 13 s de reloj medidos por `SECONDS`, incluyendo evaluación del shell Nix y configure; no es un benchmark. Log completo (evidencia o artefacto local no incluido), estado (evidencia o artefacto local no incluido), config.log (evidencia o artefacto local no incluido), config.summary (evidencia o artefacto local no incluido).

El segundo intento del build general se detuvo con exit 2 después de compilar el núcleo: Autoconf/Make trató de lanzar automáticamente su ejecutable ARM `extract-strings` en el host x86 (`Exec format error`, exit 126 interno). El experimento no pretendía ejecutar binarios de destino, pero la regla upstream lo intentó; el kernel lo rechazó. El log original (evidencia o artefacto local no incluido) lo conserva. La corrección mínima, sin editar el código original, fue generar el encabezado en el árbol de build con la herramienta **x86_64 de Gutenprint 5.3.5** ya compilada en E0:

```sh
E1A_WORK=<RUTA_TEMPORAL_LOCAL> \
E1A_HOST_EXTRACT=<RUTA_TEMPORAL_LOCAL> \
bash docs/research/e1a/generate-host-xml.sh
# Reanudar la segunda orden nix-shell, agregando E1A_RESUME=1.
```

La generación host terminó exit 0; `xmli18n-tmp.h` contiene 809.854 bytes, SHA-256 `a8ee62fd8bd991dfaeb80171edf2712ee510911193308efe0a35a91bf1a20590`. `make` general reanudado terminó exit 0 en 1 s medido; log (evidencia o artefacto local no incluido) y estado (evidencia o artefacto local no incluido). El tiempo del intento fallido general no se midió de manera fiable. La herramienta host debe reconstruirse según E0 si su directorio temporal ya no existe; usar la misma versión fuente y no confundirla con la herramienta ARM producida por el cross-build. No se aplicó patch a Gutenprint ni se ejecutó el binario ARM con un emulador.

## Artefactos y ELF

Resultados del **árbol limpio `library-only`**, cuyo log y resumen se conservan; las rutas y prefijo `/tmp` están embebidos, por lo que los hashes no se prometen iguales al construir en otro directorio:

| Artefacto | Bytes | SHA-256 |
|---|---:|---|
| `build/src/main/.libs/libgutenprint.so` | 1.805.108 | `2c62feb999e14fc7eebdb51505dd17ba034adcbc2f1cfe7567c936a4656b7044` |
| `build/src/main/.libs/libgutenprint.a` | 2.169.976 | `6d37be1903a2c9c805a2557f9b94e922af89b9087175f52da958fc72170b71e0` |

El `make` general reanudado produjo además en el primer árbol una `.so` SHA-256 `879047089ed0f36ce2374fe12bf54841042befd6c55fa0036b2565e214bff7a4` y `.a` `396b98ad629b0d359b090670fc3d039594b62603cdf0b2eb3d788921349feb5d`. Las rutas de compilación difieren; no son una prueba de reproducibilidad bit a bit.

Se ejecutó `llvm-readelf -h -d -A -n`, `llvm-nm -D --undefined-only` y `llvm-nm -D --defined-only` mediante [audit-elf.py](e1a/audit-elf.py), comparando símbolos y versiones con `libc.so`, `libm.so`, `libdl.so` del sysroot ARM API 24. El registro completo (evidencia o artefacto local no incluido) terminó exit 0:

- ELF32 little-endian, `DYN`, máquina ARM, arquitectura ARMv7, Thumb-2 y NEON; la nota `.note.android.ident` comienza con `18 00 00 00`, API 24, e identifica r30. El comando de compilación también contiene `--target=armv7a-linux-androideabi24`.
- `DT_NEEDED` es `libm.so`, `libdl.so`, `libc.so`; SONAME `libgutenprint.so`. No hay glibc, CUPS ni biblioteca privada en esa lista; no se observó RPATH/RUNPATH ni TEXTREL en la salida. No se ha ejecutado el cargador Android.
- 62 importaciones fuertes, cero débiles y cero fuertes faltantes en el conjunto de stubs de API 24 con el mismo nombre y versión. Los símbolos `stp_init`, `stp_get_printer_by_driver`, `stp_print` y datos de módulos ESC/P2/color están exportados. El inventario estático no demuestra que se inicialicen realmente los módulos.
- `llvm-readelf -h` sobre `print-escp2.o` del build estático indicó ELF32 ARM relocatable. No se probó enlazar el `.a` a una futura biblioteca JNI.

Clang produjo 59 advertencias en el build limpio: 55 `-Wcast-align`, 1 `-Wmisleading-indentation` y 3 `-Wunused-function`; los detalles están en el log. Los casts de alineación en procesamiento de color son un riesgo ARM que exige investigación y prueba posterior; no se corrigieron ni se calificaron como inocuos.

## Fallos registrados y límites

- El primer `nix-shell` sandbox no pudo conectar al daemon y terminó exit 1; se solicitó acceso y los siguientes se ejecutaron en el entorno temporal sin modificar perfiles.
- Primer configure: exit 77 porque Clang host no encontraba `libz.so.1`; salida (evidencia o artefacto local no incluido) y config.log (evidencia o artefacto local no incluido). Se añadió zlib **host** a `NIX_LD_LIBRARY_PATH`, sin cambiar NDK ni fuentes.
- Build general: error de ejecutar generador ARM en host, y corrección por herramienta host descrita arriba. El build limpio de solo biblioteca, y el general reanudado, terminaron exit 0.
- Una primera ejecución auxiliar de `audit-elf.py` falló por una ruta `NIX_LD_LIBRARY_PATH` de zlib escrita incorrectamente; al usar la ruta de store correcta, el análisis terminó exit 0. No afectó a los binarios.
- `--with-modules=static` integra módulos al núcleo, no elimina dependencias dinámicas del `.so`. Falta verificar recursos completos, inicialización y ABI real. `STP_DATA_PATH` apunta por defecto al prefijo temporal de la compilación y debe configurarse antes de `stp_init` en una integración futura.
- No se generó APK, no se ejecutó nada en Moto B, no se accedió a USB ni se implementó JNI. La recomendación siguiente es revisar el diseño de E1-B, no ejecutarlo automáticamente.
