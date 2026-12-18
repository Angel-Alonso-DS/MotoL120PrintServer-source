# E5-A: imagen a PRN de la L120 en el host

2026-12-13, rama `e5a-image-render` desde `40887a3`. Solo host (`x86_64`): sin ADB, teléfono ni impresora. **Ningún PRN de E5-A se ha impreso**; la calidad y el encaje en papel no están evaluados.

## Toolchain

El prefijo de E0 que quedaba en `/tmp` estaba incompleto (la limpieza había borrado biblioteca, binarios y `parse-escp2`). Se reconstruyó con [`build-gutenprint.sh`](tools/build-gutenprint.sh) desde el tarball 5.3.5 (SHA-256 `f5a9f47d…68d70`) en un directorio temporal, sin CUPS y sin instalar nada: GCC 15.2.0 del sistema y GNU Make 4.4.1 ya presente en el store de Nix. El `testpattern` de ese prefijo reproduce byte a byte el PRN de E0 (`75ffab7b…355e`).

```sh
GUTENPRINT_TARBALL=<gutenprint-5.3.5.tar.xz> GP_WORK=<nuevo> bash experiments/e5a/tools/build-gutenprint.sh
GP_WORK=<ese> TEST_DIR=<nuevo> bash experiments/e5a/tools/test.sh
GP_WORK=<ese> WORK_DIR=<nuevo> bash experiments/e5a/tools/measure.sh
```

## Diseño

- [`render_core.{h,c}`](native/render_core.h): `render(fuente de filas, ancho, alto, opciones, descriptor)`, sin código de plataforma. Driver `escp2-l120`, Letter, RGB de 8 bits. Salida con búfer de 64 KiB y límite configurable (256 MiB por defecto); los mensajes de Gutenprint vuelven con el código de error. El único estado entre llamadas es la inicialización de stp. No es seguro entre hilos.
- **La fuente debe poder releer filas.** Las apaisadas (ancho > alto) se giran 90° en sentido horario por bandas, con un búfer de 8 MiB: 5 pasadas sobre la fuente para 4000×3000. En cada pasada las filas se piden en orden ascendente; Gutenprint puede saltar filas.
- Encaje: el mayor tamaño que cabe en el área imprimible sin deformar, centrado, en puntos enteros.
- El área que declara Gutenprint para el modelo 80 (L120) es de 594×783 pt: márgenes de 9 pt a los lados y abajo y **0 arriba** (`model_80.xml`). No se ha comprobado en papel que se imprima hasta el borde superior.
- Si la fuente o la escritura fallan, el descriptor puede contener un trabajo parcial que hay que descartar (`img2prn` borra el archivo).
- [`img2prn`](tools/img2prn.c) lee PPM P6; [`to-ppm.sh`](tools/to-ppm.sh) convierte JPEG/PNG con ImageMagick aplicando la orientación EXIF.
- Sin `--set` rigen los valores del driver (`Quality=Standard`, `ImageType=TextGraphics`, `MediaType=Plain`).

## Pruebas

`test.sh` terminó con código 0: 9 casos del núcleo, dos veces (con AddressSanitizer, LeakSanitizer y UBSan; y sin ellos, midiendo el heap), más `img2prn` y `to-ppm.sh`. Valgrind no está disponible. Un control negativo confirma que LeakSanitizer detecta una fuga en este entorno. El heap en uso no creció en 120 renders adicionales. La prueba de giro exige que una apaisada dé los mismos bytes que su versión ya girada, también con bandas de una fila. El rechazo de la fuente se prueba al inicio, a mitad y al final, en ambas orientaciones.

## Matriz

Imágenes sintéticas de [`make-test-images.py`](tools/make-test-images.py): `camera` 4000×3000, `portrait` 3000×4000, `small` 1024×768 (degradados, parches y ruido) y, además de las pedidas, `noise-letter` 2376×3132 (solo ruido, proporción del área imprimible) como peor caso. Parámetros fijos: Letter, `MediaType=Plain`, `PrintingMode=Color`. Las calidades son la más baja (`Economy`), la estándar (`Standard`) y dos altas (`High`, `Photo`); `HighPhoto`, `UltraPhoto` y `Best` resuelven los mismos 1440×720 que `Photo` y no se midieron.

**Esta matriz es la de E5-A, sin margen superior; con el de [E5-E](../e5c/E5-E-RESULTADOS.md) los tamaños y SHA-256 cambian, y con `--top-margin 0` se reproducen.** **Los tiempos y la memoria son del host y no predicen los del Moto.** `parse-escp2` terminó con código 0 y sin mensajes en todos los casos; es del mismo proyecto Gutenprint, no una validación independiente.

| image | Quality | ImageType | dpi | rot/passes | PRN bytes | time s (run 1, run 2) | peak RSS kB | identical | raster cmds by colour id | Job end | SHA-256 |
|---|---|---|---|---|---:|---:|---:|---|---|---|---|
| camera | Economy | Photo | 360x180 | 1/5 | 1681676 | 0.68, 0.67 | 27664 | yes | 00:34 01:34 02:34 04:34 | 1 | 7bc33e3d8bd3d9de2404a14969d6b2f2158d081a5353fc104a8d3f91b857eaa7 |
| camera | Standard | Photo | 720x360 | 1/5 | 14579833 | 3.51, 3.51 | 40856 | yes | 00:136 01:136 02:136 04:136 | 1 | 639e0f539914f0e197a8abefabee04dd9d063973784cd5f6ebbe2c9494a35c10 |
| camera | High | Photo | 720x720 | 1/5 | 29020648 | 5.93, 5.89 | 58268 | yes | 00:273 01:273 02:273 04:273 | 1 | 2dcf5dcb206dfdbd36ab88c6a00d0e21795bd03712250ad171ffb511a4f17cf7 |
| camera | Photo | Photo | 1440x720 | 1/5 | 57059560 | 10.47, 10.50 | 93360 | yes | 00:546 01:547 02:546 04:547 | 1 | b35afc5c369703e33961a3ee215cb9388fa4974332a968c131cd90225b0423e1 |
| portrait | Economy | Photo | 360x180 | 0/1 | 1686379 | 0.64, 0.63 | 19460 | yes | 00:31 01:34 02:34 04:34 | 1 | c604ed3ec864d2317088682410e142f1194aaa86c2f2236438c211dbff1ea2eb |
| portrait | Standard | Photo | 720x360 | 0/1 | 14594717 | 3.42, 3.39 | 32644 | yes | 00:125 01:136 02:136 04:136 | 1 | b091afea40949e201a1880a1c93f9fc98161dcc953391a0b5412cf967f8e4043 |
| portrait | High | Photo | 720x720 | 0/1 | 29208679 | 5.85, 5.85 | 50064 | yes | 00:251 01:273 02:273 04:273 | 1 | 5c2e502892702fb10c635f03f8817e62768d8f73752d5746919d7df2c2f3f8f2 |
| portrait | Photo | Photo | 1440x720 | 0/1 | 57333648 | 10.34, 10.25 | 85172 | yes | 00:502 01:547 02:546 04:547 | 1 | 464fd1ff97917df87d2771ce71e855361e88c54a65ecdc0cb6bb316a122164dd |
| small | Economy | Photo | 360x180 | 1/1 | 1563757 | 0.19, 0.18 | 21688 | yes | 00:34 01:34 02:34 04:34 | 1 | 8b44ad09e4b5bf6cbbed3421b64c9a7f676ee6bfcfecc862d560396c05b3e74b |
| small | Standard | Photo | 720x360 | 1/1 | 14294778 | 2.31, 2.38 | 34956 | yes | 00:136 01:136 02:136 04:136 | 1 | 9596c4e26b04ca55020f41bfa611042beaa2c80636f8d332fd40a1e6a6b5f5fe |
| small | High | Photo | 720x720 | 1/1 | 28487609 | 4.65, 4.70 | 52376 | yes | 00:273 01:273 02:273 04:273 | 1 | 635366bee269e951b9024da9cc44f1e3a343a4641c83e24d81d286b156d345f5 |
| small | Photo | Photo | 1440x720 | 1/1 | 55879702 | 8.86, 8.78 | 87480 | yes | 00:546 01:547 02:546 04:547 | 1 | aaf9dd7214591278588b93709579cb4d58fa8ec45562d8d9617ba8dfdbd1a1ab |
| noise-letter | Economy | Photo | 360x180 | 0/1 | 4006149 | 0.67, 0.64 | 19460 | yes | 00:34 01:34 02:34 04:34 | 1 | 7cf17c31a9e665cffe4d1fdd16ed25afe00afbeedd24e955fc0baeda20f926cb |
| noise-letter | Standard | Photo | 720x360 | 0/1 | 19810993 | 3.66, 3.60 | 32900 | yes | 00:136 01:136 02:136 04:136 | 1 | ae9136afa61412428205f364a7241a7bc2659c449c0cbb24445cfc9fe59aa4e2 |
| noise-letter | High | Photo | 720x720 | 0/1 | 39652291 | 6.89, 6.66 | 50444 | yes | 00:273 01:273 02:273 04:273 | 1 | fb86fc18ed8c85dcfe0b3e98f865b2304f2493f90f4a354f2477225342c3e24b |
| noise-letter | Photo | Photo | 1440x720 | 0/1 | 78886391 | 12.29, 12.10 | 86064 | yes | 00:546 01:547 02:546 04:547 | 1 | ea23139a59702e3ae3d1bdae6e4d9101e907cb94ca5684b2b92a4eaed617cc58 |
| camera | Draft | Photo | 360x360 | 1/5 | 4100691 | 1.52, 1.48 | 31984 | yes | 00:68 01:68 02:68 04:68 | 1 | 804c0b7d2e4ab2a436d2a5bbc85d738a4264c760dba50c77ae71d0ac3dbe37cd |
| camera | Standard | TextGraphics | 720x360 | 1/5 | 14628704 | 3.47, 3.43 | 41596 | yes | 00:136 01:136 02:136 04:136 | 1 | 19718a2d61d0a0ecc1f794ae9f23215b489eefe771b4c96c2f41a5269694a11e |

Memoria de referencia sin imagen (`--list-options`): 12.284 kB.

Observaciones: el tamaño depende de la página y la resolución, no de los píxeles de origen (`small` pesa casi lo mismo que `camera`). Con `ImageType=TextGraphics` el PRN de `camera` cambia poco en tamaño (+0,3 %), pero es un flujo distinto.

## Recomendación para la primera foto

`Quality=Standard` (720×360), `MediaType=Plain`, `PrintingMode=Color`, `ImageType=Photo`. Unos 14,6 MB, 3,5 s y 41 MB de pico en el host. Respecto de `Standard`, `High` duplica el tamaño y tarda 1,7 veces más; `Photo` lo cuadruplica y tarda 3 veces más. Es una elección por equilibrio: **la calidad en papel no está evaluada**, y `Draft` (4,1 MB) es la alternativa si el tamaño o la duración resultan un problema.

## Tamaño máximo para una página carta (entrada para E5-B)

El área imprimible son 89,7 in². Con 4 colores y 2 bits por punto, el raster sin comprimir ocupa `dpi_h × dpi_v` bytes por in²; la compresión puede expandirlo en torno a un 1 % en el peor caso, más comandos.

| Quality | Cota de raster sin comprimir | Peor caso medido (`noise-letter`) | Límite propuesto |
|---|---:|---:|---:|
| Standard | 23,3 MB | 19.810.993 | 32 MiB |
| High | 46,5 MB | 39.652.291 | 64 MiB |
| Photo | 93,0 MB | 78.886.391 | 128 MiB |

Recomendación para E5-B: fijar `Standard` y un límite de **32 MiB** (unas 20 veces el actual, 1.674.316). El límite actual está en tres sitios: `TransferController.MAX_JOB_BYTES` (además carga el trabajo entero en un `ByteArray`), la restricción `CHECK` de `Custody` (que guarda el PRN como un BLOB) y el `CHECK` y la validación de `PhysicalAuthority`.

## Riesgos para el ARMv7 del Moto

- **CursorWindow:** Android 7 usa ventanas de 2 MB por defecto; leer un BLOB de 15 MB de una vez probablemente falle. E5-B debería guardar el PRN en un archivo o por trozos. No probado.
- **Memoria:** además del núcleo (unos 41 MB en el host con `Standard`), decodificar una foto de 12 MP a RGB ocupa 36 MB si se hace entera; con 32 bits el margen es menor. `stp_malloc` aborta el proceso si no hay memoria.
- **Fuente releíble:** para girar, un decodificador JPEG secuencial no sirve directamente; habrá que volcar a un RGB temporal (36 MB) o decodificar por regiones.
- **Tiempo:** no medido en ARM; no se extrapola.
- **Transferencia:** en E2-P4-D, 1.674.316 bytes tardaron 29 s, incluida la espera a la impresora. No permite predecir cuánto tardarán 15–20 MB; hay que medirlo, y revisar batería y el tiempo de espera por escritura.
- **Remuestreo:** Gutenprint puede saltar filas de origen (`image.h`) y el núcleo no promedia antes; reducir una foto grande puede producir aliasing (no evaluado).

## Licencias

El núcleo y `img2prn` enlazan `libgutenprint` (GPL-2.0-or-later); el código propio es GPL-3.0-or-later, y la combinación se distribuiría bajo GPL-3.0-or-later. No se incorporó código de Gutenprint (solo su API pública), así que `THIRD_PARTY_NOTICES.md` no cambia. ImageMagick es una herramienta externa del host. La distribución de APK sigue sin autorizar.

## Anexo: opciones enumeradas

Salida literal de `img2prn --list-options` (Letter y valores por defecto del driver). `active=0` indica que el driver no usa el parámetro con esa configuración.

```
driver=escp2-l120 PageSize=Letter parameters=338
Density type=double level=1 active=1 default=1 range=0.1..8
DitherAlgorithm type=string_list level=1 active=1 default=None values=12
    None | Default
    EvenTone | EvenTone
    HybridEvenTone | Hybrid EvenTone
    Adaptive | Adaptive Hybrid
    Ordered | Ordered
    OrderedNew | Ordered New
    Fast | Fast
    VeryFast | Very Fast
    Floyd | Hybrid Floyd-Steinberg
    Predithered | Predithered Input
    Segmented | Drop Size Segmented
    SegmentedNew | Drop Size Segmented New
Quality type=string_list level=0 active=1 default=Standard values=9
    None | Manual Control
    Economy | Economy
    Draft | Draft
    Standard | Standard
    High | High
    Photo | Photo
    HighPhoto | Super Photo
    UltraPhoto | Ultra Photo
    Best | Best
PageSize type=string_list level=0 active=1 default=Letter values=80
    Letter | Letter
    Legal | Legal
    Executive | Executive
    Postcard | Postcard
    CD5Inch | CD - 5 inch
    CD3Inch | CD - 3 inch
    CDCustom | CD - Custom
    w216h360 | 3x5
    w252h360 | 3 1/2 x5
    w252h360J | L
    w144h432 | 2x6
    w288h432 | 4x6
    w288h432J | KG
    w324h495 | Epson 4x6 Photo Paper (tear-off borders)
    w297h421 | Epson L Photo Paper (tear-off borders)
    w288h576 | 4x8
    w360h504 | 5x7
    w360h504J | 2L
    w360h576 | 5x8
    w432h576 | 6x8
    w432h648 | 6x9
    c8x10 | 8x10
    c8x10J | Rokukire
    Statement | Manual
    w360h360 | 5x5
    w576h864 | 8x12
    A4 | A4
    A5 | A5
    A6 | A6
    A7 | A7
    A8 | A8
    w609h864 | RA4
    ISOB5 | B5 ISO
    ISOB6 | B6 ISO
    ISOB7 | B7 ISO
    ISOB8 | B8 ISO
    B5 | B5 JIS
    B6 | B6 JIS
    B7 | B7 JIS
    B8 | B8 JIS
    C5 | C5
    w354h918 | B6-C4
    C6 | C6
    DL | DL
    w229h459 | C7-6
    C7 | C7
    C8 | C8
    EA5 | EA5
    w612h936 | American foolscap
    w535h697 | Crown Quarto
    w569h731 | Large Crown Quarto
    w348h527 | Crown Octavo
    w365h561 | Large Crown Octavo
    w391h612 | Demy Octavo
    w442h663 | Royal Octavo
    w314h504 | Small paperback
    w314h513 | Penguin small paperback
    cw365h561 | Penguin large paperback
    w283h425 | 10cm x 15cm
    w283h420 | Hagaki Card
    w420h567 | Oufuku Card
    w340h666 | Japanese long envelope #3
    w255h581 | Japanese long envelope #4
    w297h666 | Japanese Western-style envelope #4
    w277h538 | Japanese Western-style envelope #6
    COM10 | Commercial 10
    w315h414 | A2 Invitation
    Monarch | Monarch Envelope
    w288h387 | 4x5 3/8
    w288h504 | 4x7
    w288h512 | Wide 101.6x180.6
    w155h244 | Credit Card
    w155h257 | Japanese Business Card
    w283h566 | Wide Postcard
    w612h935 | Chilean Office
    LegalIndia | Legal (India)
    Oficio | Oficio
    B-Oficio |  Brazil Oficio
    M-Oficio | Mexico Oficio
    Custom | Custom
MediaType type=string_list level=0 active=1 default=Plain values=19
    Plain | Plain Paper
    PlainFast | Plain Paper Fast Load
    Postcard | Postcard
    GlossyFilm | Glossy Film
    Transparency | Transparencies
    Envelope | Envelopes
    BackFilm | Back Light Film
    Matte | Matte Paper
    MatteHeavy | Matte Paper Heavyweight
    Inkjet | Inkjet Paper
    Coated | Photo Quality Inkjet Paper
    Photo | Photo Paper
    GlossyPhoto | Premium Glossy Photo Paper
    Semigloss | Premium Semigloss Photo Paper
    Luster | Premium Luster Photo Paper
    GlossyPaper | Photo Quality Glossy Paper
    Ilford | Ilford Heavy Paper
    ColorLife | ColorLife Paper
    Other | Other
InputSlot type=string_list level=0 active=0 default=- values=0
Duplex type=string_list level=0 active=0
CDInnerRadius type=string_list level=0 active=0 default=- values=0
CDOuterDiameter type=dimension level=1 active=0
CDInnerDiameter type=dimension level=1 active=0
CDXAdjustment type=dimension level=1 active=0
CDYAdjustment type=dimension level=1 active=0
CDAllowOtherMedia type=boolean level=1 active=0 default=0
Resolution type=string_list level=1 active=1 default=None values=10
    None | Default
    360x180sw | 360 x 180 DPI Draft
    360sw | 360 DPI
    720x360sw | 720 x 360 DPI
    720sw | 720 DPI
    1440x720sw | 1440 x 720 DPI
    2880x720sw | 2880 x 720 DPI
    1440x1440sw | 1440 x 1440 DPI
    2880x1440sw | 2880 x 1440 DPI
    2880x2880sw | 2880 x 2880 DPI
InkType type=string_list level=3 active=1 default=None values=3
    None | Standard
    CMYK | Four Color Standard
    RGB | Three Color Composite
UseGloss type=boolean level=0 active=0 default=0
InkSet type=string_list level=0 active=1 default=None values=3
    None | EPSON Standard Inks
    Quadtone | Quadtone
    MISQuadtone | MIS Quadtone
PrintingDirection type=string_list level=2 active=1 default=None values=3
    None | Automatic
    Bidirectional | Bidirectional
    Unidirectional | Unidirectional
FullBleed type=boolean level=0 active=1 default=0
Weave type=string_list level=2 active=1 default=None values=6
    None | Standard
    Alternate | Alternate Fill
    Ascending | Ascending Fill
    Descending | Descending Fill
    Ascending2X | Ascending Double
    Staggered | Nearest Neighbor Avoidance
OutputOrder type=string_list level=0 active=0 default=Reverse values=0
AlignmentPasses type=int level=6 active=0 default=4 range=-2147483648..2147483647
AlignmentChoices type=int level=6 active=0 default=15 range=-2147483648..2147483647
InkChange type=int level=6 active=0 default=0 range=-2147483648..2147483647
AlternateAlignmentPasses type=int level=6 active=0 default=0 range=-2147483648..2147483647
AlternateAlignmentChoices type=int level=6 active=0 default=0 range=-2147483648..2147483647
SupportsPacketMode type=boolean level=6 active=0 default=1
InterchangeableInk type=boolean level=6 active=0 default=0
InkChannels type=int level=6 active=0 default=4 range=-2147483648..2147483647
RawChannelNames type=string_list level=6 active=0 default=Black values=4
    Black | Black
    Cyan | Cyan
    Magenta | Magenta
    Yellow | Yellow
CommandFilterName type=string_list level=6 active=1 default=- values=1
    commandtoepson | commandtoepson
CommandFilterCommands type=string_list level=6 active=1 default=- values=2
    Clean | Clean
    PrintSelfTestPage | Print self-test page
ChannelNames type=string_list level=6 active=0 default=Black values=4
    Black | Black
    Cyan | Cyan
    Magenta | Magenta
    Yellow | Yellow
PrintingMode type=string_list level=0 active=1 default=Color values=2
    Color | Color
    BW | Black and White
RawChannels type=string_list level=0 active=1 default=None values=4
    None | None
    1 | 1
    3 | 3
    4 | 4
CyanHueCurve type=curve level=5 active=0
MagentaHueCurve type=curve level=5 active=0
YellowHueCurve type=curve level=5 active=0
BlueHueCurve type=curve level=5 active=0
OrangeHueCurve type=curve level=5 active=0
RedHueCurve type=curve level=5 active=0
GreenHueCurve type=curve level=5 active=0
escp2_max_hres type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_max_vres type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_min_hres type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_min_vres type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_nozzles type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_black_nozzles type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_fast_nozzles type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_min_nozzles type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_min_black_nozzles type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_min_fast_nozzles type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_nozzle_start type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_black_nozzle_start type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_fast_nozzle_start type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_nozzle_separation type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_black_nozzle_separation type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_fast_nozzle_separation type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_separation_rows type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_roll_lb type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_max_paper_width type=dimension level=6 active=1
escp2_max_paper_height type=dimension level=6 active=1
escp2_min_paper_width type=dimension level=6 active=1
escp2_min_paper_height type=dimension level=6 active=1
escp2_max_imageable_width type=dimension level=6 active=1
escp2_max_imageable_height type=dimension level=6 active=1
escp2_extra_feed type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_pseudo_separation_rows type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_base_separation type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_resolution_scale type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_initial_vertical_offset type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_black_initial_vertical_offset type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_printing_initial_vertical_offset type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_max_black_resolution type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_zero_margin_offset type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_extra_720dpi_separation type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_micro_left_margin type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_min_horizontal_position_alignment type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_base_horizontal_position_alignment type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_bidirectional_upper_limit type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_physical_channels type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_left_margin type=dimension level=6 active=1
escp2_right_margin type=dimension level=6 active=1
escp2_top_margin type=dimension level=6 active=1
escp2_bottom_margin type=dimension level=6 active=1
escp2_ink_type type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_bits type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_base_res type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_alignment_passes type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_alignment_choices type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_alternate_alignment_passes type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_alternate_alignment_choices type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_cd_page_width type=dimension level=6 active=1
escp2_cd_page_height type=dimension level=6 active=1
escp2_cd_x_offset type=dimension level=6 active=1
escp2_cd_y_offset type=dimension level=6 active=1
escp2_paper_extra_bottom type=int level=6 active=1 default=0 range=-2147483648..2147483647
escp2_preinit_sequence type=raw level=6 active=1
escp2_preinit_remote_sequence type=raw level=6 active=1
escp2_postinit_remote_sequence type=raw level=6 active=1
escp2_vertical_borderless_sequence type=raw level=6 active=1
CyanDensity type=double level=1 active=1 default=1 range=0..2
MagentaDensity type=double level=1 active=1 default=1 range=0..2
YellowDensity type=double level=1 active=1 default=1 range=0..2
BlackDensity type=double level=1 active=1 default=1 range=0..2
BlueDensity type=double level=1 active=0 default=1 range=0..2
OrangeDensity type=double level=1 active=0 default=1 range=0..2
RedDensity type=double level=1 active=0 default=1 range=0..2
GreenDensity type=double level=1 active=0 default=1 range=0..2
GlossLimit type=double level=1 active=0 default=1 range=0..2
DropSize1 type=double level=5 active=1 default=1 range=0..1
DropSize2 type=double level=5 active=1 default=0 range=0..1
DropSize3 type=double level=5 active=1 default=0 range=0..1
LightCyanValue type=double level=5 active=0 default=1 range=0..5
LightCyanTrans type=double level=5 active=0 default=1 range=0..5
LightCyanScale type=double level=5 active=0 default=1 range=0..5
LightMagentaValue type=double level=5 active=0 default=1 range=0..5
LightMagentaScale type=double level=5 active=0 default=1 range=0..5
LightMagentaTrans type=double level=5 active=0 default=1 range=0..5
DarkYellowValue type=double level=5 active=0 default=1 range=0..5
DarkYellowTrans type=double level=5 active=0 default=1 range=0..5
DarkYellowScale type=double level=5 active=0 default=1 range=0..5
GrayValue type=double level=5 active=0 default=1 range=0..5
GrayTrans type=double level=5 active=0 default=1 range=0..5
GrayScale type=double level=5 active=0 default=1 range=0..5
DarkGrayValue type=double level=5 active=0 default=1 range=0..5
DarkGrayTrans type=double level=5 active=0 default=1 range=0..5
DarkGrayScale type=double level=5 active=0 default=1 range=0..5
LightGrayValue type=double level=5 active=0 default=1 range=0..5
LightGrayTrans type=double level=5 active=0 default=1 range=0..5
LightGrayScale type=double level=5 active=0 default=1 range=0..5
Gray3Value type=double level=5 active=0 default=1 range=0..5
Gray3Trans type=double level=5 active=0 default=1 range=0..5
Gray3Scale type=double level=5 active=0 default=1 range=0..5
Gray2Value type=double level=5 active=0 default=1 range=0..5
Gray2Trans type=double level=5 active=0 default=1 range=0..5
Gray2Scale type=double level=5 active=0 default=1 range=0..5
Gray1Value type=double level=5 active=0 default=1 range=0..5
Gray1Trans type=double level=5 active=0 default=1 range=0..5
Gray1Scale type=double level=5 active=0 default=1 range=0..5
HGray5Value type=double level=5 active=1 default=1 range=0..5
HGray5Trans type=double level=5 active=1 default=1 range=0..5
HGray5Scale type=double level=5 active=1 default=1 range=0..5
HGray4Value type=double level=5 active=1 default=1 range=0..5
HGray4Trans type=double level=5 active=1 default=1 range=0..5
HGray4Scale type=double level=5 active=1 default=1 range=0..5
HGray3Value type=double level=5 active=1 default=1 range=0..5
HGray3Trans type=double level=5 active=1 default=1 range=0..5
HGray3Scale type=double level=5 active=1 default=1 range=0..5
HGray2Value type=double level=5 active=1 default=1 range=0..5
HGray2Trans type=double level=5 active=1 default=1 range=0..5
HGray2Scale type=double level=5 active=1 default=1 range=0..5
HGray1Value type=double level=5 active=1 default=1 range=0..5
HGray1Trans type=double level=5 active=1 default=1 range=0..5
HGray1Scale type=double level=5 active=1 default=1 range=0..5
BlackTrans type=double level=5 active=1 default=0.5 range=0..1
GCRLower type=double level=5 active=1 default=0.05 range=0..1
GCRUpper type=double level=5 active=1 default=0.9 range=0..5
SubchannelCutoff type=double level=5 active=1 default=1 range=0..1
PageDryTime type=double level=4 active=0 default=0 range=0..60
ScanDryTime type=double level=4 active=0 default=0 range=0..10
ScanMinDryTime type=double level=4 active=0 default=0 range=0..10
BandEnhancement type=int level=3 active=1 default=0 range=0..4
PaperThickness type=int level=4 active=0 default=0 range=0..255
VacuumIntensity type=int level=4 active=0 default=0 range=0..255
FeedSequence type=int level=4 active=1 default=0 range=0..255
PrintMethod type=int level=4 active=0 default=0 range=0..255
PlatenGap type=int level=4 active=0 default=0 range=0..255
FeedAdjustment type=int level=4 active=0 default=0 range=0..255
ColorCorrection type=string_list level=0 active=1 default=None values=10
    None | Default
    Accurate | High Accuracy
    Bright | Bright Colors
    Hue | Correct Hue Only
    Uncorrected | Uncorrected
    Desaturated | Desaturated
    Threshold | Threshold
    Density | Density
    Raw | Raw
    Predithered | Pre-Dithered
ChannelBitDepth type=string_list level=0 active=1 default=8 values=2
    8 | 8
    16 | 16
InputImageType type=string_list level=0 active=1 default=Grayscale values=7
    Grayscale | Grayscale
    Whitescale | Whitescale
    RGB | RGB
    CMY | CMY
    CMYK | CMYK
    KCMY | KCMY
    Raw | Raw
STPIOutputType type=string_list level=6 active=1
STPIRawChannels type=int level=6 active=1 default=1 range=1..64
SimpleGamma type=boolean level=6 active=1 default=0
Brightness type=double level=0 active=1 default=1 range=0..2
Contrast type=double level=0 active=1 default=1 range=0..4
LinearContrast type=boolean level=4 active=1 default=0
Gamma type=double level=2 active=1 default=1 range=0.1..4
AppGamma type=double level=6 active=1 default=1 range=0.1..4
CyanGamma type=double level=2 active=1 default=1 range=0..4
MagentaGamma type=double level=2 active=1 default=1 range=0..4
YellowGamma type=double level=2 active=1 default=1 range=0..4
RedGamma type=double level=2 active=0 default=1 range=0..4
GreenGamma type=double level=2 active=0 default=1 range=0..4
BlueGamma type=double level=2 active=0 default=1 range=0..4
BlackGamma type=double level=2 active=1 default=1 range=0..4
CyanBalance type=double level=2 active=1 default=1 range=0..1
MagentaBalance type=double level=2 active=1 default=1 range=0..1
YellowBalance type=double level=2 active=1 default=1 range=0..1
Saturation type=double level=0 active=1 default=1 range=0..9
InkLimit type=double level=5 active=1 default=4 range=0..4
GammaCh0 type=double level=6 active=0 default=1 range=0.1..4
GammaCh1 type=double level=6 active=0 default=1 range=0.1..4
GammaCh2 type=double level=6 active=0 default=1 range=0.1..4
GammaCh3 type=double level=6 active=0 default=1 range=0.1..4
GammaCh4 type=double level=6 active=0 default=1 range=0.1..4
GammaCh5 type=double level=6 active=0 default=1 range=0.1..4
GammaCh6 type=double level=6 active=0 default=1 range=0.1..4
GammaCh7 type=double level=6 active=0 default=1 range=0.1..4
GammaCh8 type=double level=6 active=0 default=1 range=0.1..4
GammaCh9 type=double level=6 active=0 default=1 range=0.1..4
GammaCh10 type=double level=6 active=0 default=1 range=0.1..4
GammaCh11 type=double level=6 active=0 default=1 range=0.1..4
GammaCh12 type=double level=6 active=0 default=1 range=0.1..4
GammaCh13 type=double level=6 active=0 default=1 range=0.1..4
GammaCh14 type=double level=6 active=0 default=1 range=0.1..4
GammaCh15 type=double level=6 active=0 default=1 range=0.1..4
GammaCh16 type=double level=6 active=0 default=1 range=0.1..4
GammaCh17 type=double level=6 active=0 default=1 range=0.1..4
GammaCh18 type=double level=6 active=0 default=1 range=0.1..4
GammaCh19 type=double level=6 active=0 default=1 range=0.1..4
GammaCh20 type=double level=6 active=0 default=1 range=0.1..4
GammaCh21 type=double level=6 active=0 default=1 range=0.1..4
GammaCh22 type=double level=6 active=0 default=1 range=0.1..4
GammaCh23 type=double level=6 active=0 default=1 range=0.1..4
GammaCh24 type=double level=6 active=0 default=1 range=0.1..4
GammaCh25 type=double level=6 active=0 default=1 range=0.1..4
GammaCh26 type=double level=6 active=0 default=1 range=0.1..4
GammaCh27 type=double level=6 active=0 default=1 range=0.1..4
GammaCh28 type=double level=6 active=0 default=1 range=0.1..4
GammaCh29 type=double level=6 active=0 default=1 range=0.1..4
GammaCh30 type=double level=6 active=0 default=1 range=0.1..4
GammaCh31 type=double level=6 active=0 default=1 range=0.1..4
GammaCh32 type=double level=6 active=0 default=1 range=0.1..4
GammaCh33 type=double level=6 active=0 default=1 range=0.1..4
GammaCh34 type=double level=6 active=0 default=1 range=0.1..4
GammaCh35 type=double level=6 active=0 default=1 range=0.1..4
GammaCh36 type=double level=6 active=0 default=1 range=0.1..4
GammaCh37 type=double level=6 active=0 default=1 range=0.1..4
GammaCh38 type=double level=6 active=0 default=1 range=0.1..4
GammaCh39 type=double level=6 active=0 default=1 range=0.1..4
GammaCh40 type=double level=6 active=0 default=1 range=0.1..4
GammaCh41 type=double level=6 active=0 default=1 range=0.1..4
GammaCh42 type=double level=6 active=0 default=1 range=0.1..4
GammaCh43 type=double level=6 active=0 default=1 range=0.1..4
GammaCh44 type=double level=6 active=0 default=1 range=0.1..4
GammaCh45 type=double level=6 active=0 default=1 range=0.1..4
GammaCh46 type=double level=6 active=0 default=1 range=0.1..4
GammaCh47 type=double level=6 active=0 default=1 range=0.1..4
GammaCh48 type=double level=6 active=0 default=1 range=0.1..4
GammaCh49 type=double level=6 active=0 default=1 range=0.1..4
GammaCh50 type=double level=6 active=0 default=1 range=0.1..4
GammaCh51 type=double level=6 active=0 default=1 range=0.1..4
GammaCh52 type=double level=6 active=0 default=1 range=0.1..4
GammaCh53 type=double level=6 active=0 default=1 range=0.1..4
GammaCh54 type=double level=6 active=0 default=1 range=0.1..4
GammaCh55 type=double level=6 active=0 default=1 range=0.1..4
GammaCh56 type=double level=6 active=0 default=1 range=0.1..4
GammaCh57 type=double level=6 active=0 default=1 range=0.1..4
GammaCh58 type=double level=6 active=0 default=1 range=0.1..4
GammaCh59 type=double level=6 active=0 default=1 range=0.1..4
GammaCh60 type=double level=6 active=0 default=1 range=0.1..4
GammaCh61 type=double level=6 active=0 default=1 range=0.1..4
GammaCh62 type=double level=6 active=0 default=1 range=0.1..4
GammaCh63 type=double level=6 active=0 default=1 range=0.1..4
LUTDumpFile type=file level=5 active=1
CyanCurve type=curve level=3 active=1
MagentaCurve type=curve level=3 active=1
YellowCurve type=curve level=3 active=1
BlackCurve type=curve level=3 active=1
RedCurve type=curve level=3 active=0
GreenCurve type=curve level=3 active=0
BlueCurve type=curve level=3 active=0
WhiteCurve type=curve level=3 active=0
HueMap type=curve level=4 active=1
SatMap type=curve level=4 active=1
LumMap type=curve level=4 active=1
GCRCurve type=curve level=5 active=1
CurveCh0 type=curve level=6 active=0
CurveCh1 type=curve level=6 active=0
CurveCh2 type=curve level=6 active=0
CurveCh3 type=curve level=6 active=0
CurveCh4 type=curve level=6 active=0
CurveCh5 type=curve level=6 active=0
CurveCh6 type=curve level=6 active=0
CurveCh7 type=curve level=6 active=0
CurveCh8 type=curve level=6 active=0
CurveCh9 type=curve level=6 active=0
CurveCh10 type=curve level=6 active=0
CurveCh11 type=curve level=6 active=0
CurveCh12 type=curve level=6 active=0
CurveCh13 type=curve level=6 active=0
CurveCh14 type=curve level=6 active=0
CurveCh15 type=curve level=6 active=0
CurveCh16 type=curve level=6 active=0
CurveCh17 type=curve level=6 active=0
CurveCh18 type=curve level=6 active=0
CurveCh19 type=curve level=6 active=0
CurveCh20 type=curve level=6 active=0
CurveCh21 type=curve level=6 active=0
CurveCh22 type=curve level=6 active=0
CurveCh23 type=curve level=6 active=0
CurveCh24 type=curve level=6 active=0
CurveCh25 type=curve level=6 active=0
CurveCh26 type=curve level=6 active=0
CurveCh27 type=curve level=6 active=0
CurveCh28 type=curve level=6 active=0
CurveCh29 type=curve level=6 active=0
CurveCh30 type=curve level=6 active=0
CurveCh31 type=curve level=6 active=0
CurveCh32 type=curve level=6 active=0
CurveCh33 type=curve level=6 active=0
CurveCh34 type=curve level=6 active=0
CurveCh35 type=curve level=6 active=0
CurveCh36 type=curve level=6 active=0
CurveCh37 type=curve level=6 active=0
CurveCh38 type=curve level=6 active=0
CurveCh39 type=curve level=6 active=0
CurveCh40 type=curve level=6 active=0
CurveCh41 type=curve level=6 active=0
CurveCh42 type=curve level=6 active=0
CurveCh43 type=curve level=6 active=0
CurveCh44 type=curve level=6 active=0
CurveCh45 type=curve level=6 active=0
CurveCh46 type=curve level=6 active=0
CurveCh47 type=curve level=6 active=0
CurveCh48 type=curve level=6 active=0
CurveCh49 type=curve level=6 active=0
CurveCh50 type=curve level=6 active=0
CurveCh51 type=curve level=6 active=0
CurveCh52 type=curve level=6 active=0
CurveCh53 type=curve level=6 active=0
CurveCh54 type=curve level=6 active=0
CurveCh55 type=curve level=6 active=0
CurveCh56 type=curve level=6 active=0
CurveCh57 type=curve level=6 active=0
CurveCh58 type=curve level=6 active=0
CurveCh59 type=curve level=6 active=0
CurveCh60 type=curve level=6 active=0
CurveCh61 type=curve level=6 active=0
CurveCh62 type=curve level=6 active=0
CurveCh63 type=curve level=6 active=0
ImageType type=string_list level=0 active=1 default=TextGraphics values=6
    None | Manual Control
    Text | Text
    Graphics | Graphics
    TextGraphics | Mixed Text and Graphics
    Photo | Photograph
    LineArt | Line Art
JobMode type=string_list level=0 active=1 default=Page values=2
    Page | Page
    Job | Job
PageNumber type=int level=0 active=1 default=0 range=0..2147483647
NumCopies type=int level=6 active=0 default=1 range=1..2147483647
Collate type=boolean level=6 active=0 default=0
```
