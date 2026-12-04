# E0 — Generación local Gutenprint 5.3.5 para Epson L120

Fecha: 2026-11-23. Referencia: [auditoría V0.1](gutenprint-epson-l120-v0.1.md).

## Resultado: GO para E0

Se generó dos veces, en NixOS x86_64 y sin CUPS, un flujo de 1.674.316 bytes mediante `testpattern`, con entrada `mode RGB 8` y bandas de color, seleccionando `escp2-l120`. Ambas ejecuciones terminaron con código 0 y produjeron exactamente los mismos bytes. El analizador ESC/P2 del propio proyecto reconoció comandos raster con cuatro identificadores de color distintos (`00`, `01`, `02`, `04`) y el final del trabajo. Esta evidencia es más fuerte que la mera existencia del archivo, pero no verifica visualmente la salida ni demuestra compatibilidad con una impresora real o Android. El GO se limita a la generación local bajo las condiciones indicadas.

No se usó root ni sudo, ni se accedió a USB o a la impresora. No se instaló en perfiles globales, se modificó Print Bridge, se desarrolló Android ni se modificó Git. Nix obtuvo una dependencia en su store compartido mediante su daemon; los artefactos de compilación e instalación de Gutenprint se mantuvieron bajo `<RUTA_TEMPORAL_LOCAL>`.

## Entorno y fuentes fijadas

- NixOS `26.05.20260807.ee48b14`, `x86_64-linux`, kernel `6.18.43`; Nix `2.34.8`.
- Nixpkgs: copia de canal local `<NIX_DEPENDENCIA>`; `.git-revision`: `ee48b147c18c7de1e6ec97dc74792be42724bed1`. Hash NAR calculado con `nix-hash --type sha256 --base32` sobre esa carpeta: `0qv59f9j7k90ca1c8yvhl7ysjsw6xafigpa6ibafxmxf5pmv5l1d`. El store path identifica la copia utilizada en esta máquina; la revisión Git por sí sola no garantiza que otra exportación incluya exactamente la misma metadata del canal. Para repetir exactamente, usar una copia cuyo NAR coincida. No se generó `flake.lock`.
- `nix-shell --pure` con `gcc`, `gnumake`, `pkg-config`, `perl` y `xz` desde esa copia de nixpkgs y las dependencias de `stdenv`. GCC `15.2.0`, GNU Make `4.4.1`, pkg-config `0.29.2`, glibc `2.42-67`. Nix descargó `gnumake-4.4.1` desde `cache.nixos.org` para este entorno, sin instalación en perfil.
- [Tarball oficial Gutenprint 5.3.5](https://downloads.sourceforge.net/project/gimp-print/gutenprint-5.3/5.3.5/gutenprint-5.3.5.tar.xz), SHA-256 comprobado: `f5a9f47de28530b1ae2069cfbc647a9a641baeeabe809bb0ef2b3ec5b9668d70`. Coincide con el hash documentado en la auditoría y publicado por Fossies; esto verifica coincidencia con esa referencia, no una firma criptográfica del autor. Extracción y verificación terminaron con código 0.
- En el propio tarball, `src/xml/printers/escp2.xml:100` declara `escp2-l120`, modelo `80`, parámetros `cx3500_params`.

## Revisión y configuración

La receta V0.1 no fijaba nixpkgs ni garantizaba que el resto de un bloque no interactivo permaneciera en `nix-shell`; aquí se usa la ruta fija anterior y se ejecutan scripts completos con `--run`. Se consultó la ayuda real de configure (evidencia o artefacto local no incluido) antes de configurar. Además se desactivaron explícitamente CUPS, GIMP, interfaz GTK, escputil, pruebas generales, muestras, traducciones y documentación. Se habilitó `testpattern` y se eligieron módulos estáticos.

`configure` terminó con código 0. Su resumen completo (evidencia o artefacto local no incluido) indica `Build CUPS: no`, `Build enhanced Print plugin for GIMP: no`, `Build EPSON inkjet utility: no`, `Build test programs: no`, `Build testpattern generator: yes` y `Use modules: static`. La biblioteca compartida y estática se construyeron ambas; que los **módulos** sean estáticos no significa que el ejecutable completo lo sea. `ldd` mostró `libgutenprint.so.9` del directorio temporal, `libm`, `libc` y el cargador de glibc, sin `libcups`. `make -j2` y `make install` terminaron con código 0; la instalación fue únicamente en el prefijo temporal. No aparecieron líneas `warning:` ni `error:` en el log de compilación. El build general puede compilar código de otras familias dentro del núcleo; no se afirma que se haya aislado solo el controlador Epson.

## Comandos ejecutados

La ruta de trabajo de esta ejecución fue `E0=<RUTA_TEMPORAL_LOCAL>`; se creó con `mktemp -d <RUTA_TEMPORAL_LOCAL>`. Las siguientes órdenes describen la ejecución; al repetir, sustituir esa ruta por el directorio temporal propio. La captura de logs conserva la salida completa de las etapas principales.

```sh
curl -fL --connect-timeout 15 --max-time 120 \
  -o gutenprint-5.3.5.tar.xz \
  https://downloads.sourceforge.net/project/gimp-print/gutenprint-5.3/5.3.5/gutenprint-5.3.5.tar.xz
sha256sum gutenprint-5.3.5.tar.xz
tar -xf gutenprint-5.3.5.tar.xz
cd gutenprint-5.3.5
./configure --help > ../configure-help.txt
```

Con `E0` y `NIXPKGS` fijados a las rutas arriba indicadas, se ejecutó `nix-shell` para cada etapa, siempre con la misma lista de dependencias y `--pure`:

```sh
nix-shell -I nixpkgs="$NIXPKGS" -p gcc gnumake pkg-config perl xz --pure --run "bash $E0/configure-e0.sh"
nix-shell -I nixpkgs="$NIXPKGS" -p gcc gnumake pkg-config perl xz --pure --run "bash $E0/build-e0.sh"
```

El contenido efectivo de los scripts, con `E0` reemplazando la ruta absoluta usada, fue:

```sh
# configure-e0.sh; se ejecuta con set -euo pipefail
cd "$E0/gutenprint-5.3.5"
./configure --prefix="$E0/stage" --without-cups --without-gimp2 \
  --disable-libgutenprintui2 --disable-escputil --disable-test \
  --enable-testpattern --disable-samples --disable-nls --without-doc \
  --with-modules=static 2>&1 | tee "$E0/configure-output.log"

# build-e0.sh; se ejecuta con set -euo pipefail
cd "$E0/gutenprint-5.3.5"
make -j2 > "$E0/build.log" 2>&1
make install > "$E0/install.log" 2>&1
```

Los scripts reales usaron rutas absolutas literales, no dependieron de exportar `E0` al shell puro. Para repetir el fragmento de arriba, exportar `E0` dentro de los scripts o sustituirlo por la ruta literal. La opción `pipefail` preservó errores de `configure` aun usando `tee`.

La entrada se derivó de `src/testpattern/testpattern.sample`, sin modificar el código fuente. Se cambiaron el controlador y cuatro parámetros específicos del otro modelo; se conservaron `PageSize Letter`, `DitherAlgorithm Ordered`, `mode RGB 8`, ubicación `hsize/vsize 0.33`, `left/top 0.66` y las bandas originales, incluidas C/M/Y. Resolución, tipo de tinta, fuente y medio se dejaron a los valores predeterminados aceptados por el controlador; no se registraron aquí sus valores efectivos, por lo que no deben suponerse. La [entrada](e0-evidencia/l120.pattern) conserva los avisos upstream; PUBLICATION-04 añadió solo comentarios de procedencia y actualizó el hash de entrada, sin repetir la generación del PRN.

```sh
cd "$E0"
sed -e 's/^printer escp2-870;/printer escp2-l120;/' \
    -e '/^parameter Resolution /d' -e '/^parameter InputSlot /d' \
    -e '/^parameter MediaType /d' -e '/^parameter InkType /d' \
    gutenprint-5.3.5/src/testpattern/testpattern.sample > l120.pattern
stage/bin/testpattern < l120.pattern > run1.prn 2> run1.log
stage/bin/testpattern < l120.pattern > run2.prn 2> run2.log
sha256sum l120.pattern run1.prn run2.prn
wc -c run1.prn run2.prn
cmp run1.prn run2.prn
cd gutenprint-5.3.5
test/parse-escp2 -v < "$E0/run1.prn" > "$E0/parse-verbose.log" 2> "$E0/parse-verbose.err"
```

La generación y el análisis se ejecutaron con los ejecutables ya construidos; no es necesario Nix para invocarlos en esta misma máquina mientras existan sus dependencias y ruta temporal. No se dirigió la salida a una cola, puerto ni dispositivo.

## Medidas y comprobaciones

| Comprobación | Resultado observado |
|---|---|
| `testpattern`, primera y segunda ejecución | exit 0 en ambas; stderr: 46 puntos y un salto de línea por ejecución, sin errores. run1.log (evidencia o artefacto local no incluido), run2.log (evidencia o artefacto local no incluido). |
| Tamaño, ambos archivos | 1.674.316 bytes cada uno. |
| SHA-256 de `l120.pattern` | `3a7bf03a1573837d186eb89c45e03dc117e2a45b4e51327a97e2c2be4f434f0a` |
| SHA-256 de cada `.prn` | `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e` |
| `cmp run1.prn run2.prn` | exit 0, archivos idénticos byte a byte. |
| `test/parse-escp2 -v` | exit 0; stderr vacío; comandos `ESC i` con identificadores de color `00`: 48, `01`: 39, `02`: 39 y `04`: 39; también registra `Job end`. Traza completa (evidencia o artefacto local no incluido). |

El analizador es del mismo proyecto y no es una validación independiente ni una interpretación exhaustiva del protocolo. Los identificadores y el raster muestran que el flujo no consta solo de cabecera o de un único canal, pero no demuestran deposición correcta de tintas, fidelidad cromática ni aceptación física. La reproducción observada es de dos ejecuciones con el mismo binario y entorno, no de dos compilaciones independientes ni de otra máquina. Los archivos `.prn` permanecen en el directorio temporal mientras exista; se conservan hashes y traza aquí, no los datos binarios en el repositorio.

## Errores y evidencia

- El primer `curl` dentro del sandbox falló con exit 6 por resolución DNS. Se repitió con el permiso de red requerido y terminó con exit 0.
- `nix-shell` dentro del sandbox falló con exit 1 al conectar con el socket del daemon. Se repitió con permiso para el daemon; se usó el store Nix, no instalación global en perfil. Las etapas `configure` y compilación posteriores también necesitaron ese acceso.
- Una primera invocación del analizador sobre `test/parse-escp2.in` terminó con exit 2: `Can't exec @PERL@ ...`. Era la plantilla sin sustituir; se usó después `test/parse-escp2`, el archivo producido por `configure`, que terminó con exit 0. No se modificaron fuentes ni el flujo.
- `configure`, `make`, instalación, generaciones y comparación terminaron con exit 0. El log de configuración, log Autoconf, compilación e instalación se conservaron respectivamente en configure-output.log (evidencia o artefacto local no incluido), config.log (evidencia o artefacto local no incluido), build.log (evidencia o artefacto local no incluido) e install.log (evidencia o artefacto local no incluido).

El siguiente paso recomendado, sujeto a revisión de E0, es diseñar un experimento separado para compilar y ejecutar el núcleo en Android API 24 con la ABI real del dispositivo, aún sin impresora. Una eventual prueba física y su transporte USB requieren autorización y criterios propios; E0 no los valida.

La huella de la copia con aviso PUBLICATION-04 es `354c67972425dfc690da99d4f534b56f048c04fc73be3aeb506bc1d9fa4adb69`; la tabla anterior registra la huella histórica, no la del archivo anotado. Los parámetros no cambiaron, pero no se repitió la generación.
