# Desarrollo y ejecución local

Trabaje desde la raíz del repositorio. **No existe un sistema de build global (como Gradle) ni una aplicación integrada de servidor LAN lista.** Cada etapa bajo [experiments/](../experiments/README.md) es independiente y puede compilar archivos fuente de etapas anteriores. El dispositivo de referencia es Android 7 (API 24, ABI `armeabi-v7a`).

> Los comandos se seleccionan por etapa; consulte cada script antes de ejecutarlo. Compilación contra stubs no equivale a ejecución en API 24.

## 1. Dependencias y toolchain

| Componente | Uso | Observaciones verificadas en scripts |
|---|---|---|
| **Host Linux `x86_64` + Bash + Python 3** | Todos los scripts de build, prueba y auditoría | Utilidades estándar usadas: `sha256sum`, `cmp`, `tar`, `mkdir`. |
| **JDK (`JAVA_HOME`)** | Compilación y ejecución JVM (`java`, `javac`, `jar`, `keytool`) | Los scripts Kotlin compilan con `-jvm-target 1.8`. `e1b/tools/test-cleanup.sh` usa cabeceras JNI de `$JAVA_HOME/include`. |
| **Kotlin (`KOTLIN_HOME`)** | Compilación de fuentes y pruebas (`kotlinc` y `kotlin-stdlib.jar`) | `build.sh` empaqueta `$KOTLIN_HOME/lib/kotlin-stdlib.jar` al generar DEX. |
| **Android SDK (`ANDROID_SDK` / `ANDROID_JAR`)** | Compilación contra stubs y empaquetado de APKs diagnósticos | Los `build.sh` en esta copia usan `build-tools/36.0.0` (`aapt2`, `aapt`, `zipalign`, `apksigner`), `build-tools/37.0.0/d8` (`--min-api 24`) y `platforms/android-36.1/android.jar`. |
| **SQLite JDBC + SLF4J (`SQLITE_JDBC`, `SLF4J_API`)** | Pruebas host de persistencia SQLite (`e2c2c-persistence`) | JARs externos pasados en classpath a `kotlinc` y `java`; no están incluidos en el repositorio. |
| **Toolchain nativo C/E0/E1-A** | `E0`, `E1-A` y pruebas/build nativos de `e1b` | Gutenprint `5.3.5` (tarball verificado por SHA-256), `gcc`, `make`, `pkg-config`, `perl`, `xz` y Android NDK `r30` (`30.0.16248370`, sysroot `armv7a-linux-androideabi24`). En NixOS los scripts usan `nix-shell --pure`, `NIX_CC`, `NIX_LD`, `NIX_LD_LIBRARY_PATH` y `E1A_HOST_ZLIB`. |

**Advertencia sobre Android API 24:** Compilar contra `platforms/android-36.1/android.jar` (stubs de SDK 36.1) con `--min-api 24` verifica firma de tipos en tiempo de compilación, **no demuestra compatibilidad binaria ni comportamiento real en Android 7**.

## 2. Variables de entorno

### Comunes para compilación y pruebas Kotlin/Android

- `JAVA_HOME`: Ruta raíz del JDK.
- `KOTLIN_HOME`: Ruta raíz del compilador Kotlin (`bin/kotlinc` y `lib/kotlin-stdlib.jar`).
- `ANDROID_SDK`: Ruta raíz del Android SDK (para `build.sh` y `e2c2c-persistence/tools/compile-android.sh`).
- `ANDROID_JAR`: Ruta directa a `android.jar` (exigida por `experiments/e2p1/tools/test.sh`).
- `TEST_DIR`: Directorio temporal **que aún no exista** para resultados de pruebas (`test.sh` ejecuta `mkdir "$TEST_DIR"` y falla si ya existe).
- `BUILD_DIR`: Directorio de salida **que aún no exista** para `experiments/e2c2c-persistence/tools/compile-android.sh`.
- `PRN_FILE`: Ruta a un archivo PRN de referencia generado en E0/E1-B (1.674.316 bytes). Requerido por `e2c1/tools/test-real.sh`, `e2c2a/tools/test.sh`, `e2c2c/tools/test-integration.sh`, `e2c2c-persistence/tools/test.sh`, `e2c2c-r2/tools/test.sh` y `e2d1/tools/test.sh` (opcional en `e2c1/tools/test-integrity.sh`).

### Específicas por subsistema

- **Persistencia SQLite en host (`e2c2c-persistence/tools/test.sh`):**
  - `SQLITE_JDBC`: Ruta al JAR del driver `sqlite-jdbc`.
  - `SLF4J_API`: Ruta al JAR de `slf4j-api`.
- **Compilación de APKs por etapa (`*/tools/build.sh`):**
  - Variable de trabajo dedicada **que aún no exista**: `E1B_WORK`, `E2A_WORK`, `E2B_WORK`, `E2C1_WORK`, `E2C15_WORK`, `E2C2A_WORK`, `E2C2C_WORK`, `E2C2CR1_WORK`, `E2C2CR2_WORK`, `E2D1_WORK`.
  - Los scripts `build.sh` actuales en esta copia también exigen `NIX_LD` y `NIX_LD_LIBRARY_PATH` al invocar herramientas del SDK en NixOS (excepto `e2a/tools/build.sh`, que solo requiere `E2A_WORK`, `ANDROID_SDK`, `KOTLIN_HOME`, `JAVA_HOME`).
- **Compilación nativa (`E0`, `E1-A`, `e1b`):**
  - `E0_WORK`, `E1A_WORK`, `ANDROID_NDK`, `NIX_CC`, `E1A_HOST_ZLIB`, `E1A_HOST_EXTRACT` y banderas opcionales `E1A_LIBRARY_ONLY`, `E1A_RESUME`, `E1A_TARGET_ONLY`.

## 3. Ejecución de pruebas host sin dispositivo físico

Ninguno de los comandos siguientes requiere teléfono conectado, ADB ni impresora. Use siempre un `TEST_DIR` nuevo en cada ejecución (por ejemplo con `mktemp -u`):

### A. Pruebas JVM sin `PRN_FILE` ni `SQLITE_JDBC`

```sh
export JAVA_HOME=/ruta/al/jdk
export KOTLIN_HOME=/ruta/a/kotlin

# Cada invocación requiere un TEST_DIR que todavía no exista:
TEST_DIR=/tmp/test-e2a bash experiments/e2a/tools/test.sh
TEST_DIR=/tmp/test-e2b bash experiments/e2b/tools/test.sh
TEST_DIR=/tmp/test-e2c1 bash experiments/e2c1/tools/test.sh
TEST_DIR=/tmp/test-e2c1-int bash experiments/e2c1/tools/test-integrity.sh
TEST_DIR=/tmp/test-e2c2c bash experiments/e2c2c/tools/test.sh
TEST_DIR=/tmp/test-e2c2c-r1 bash experiments/e2c2c-r1/tools/test.sh
```

### B. Pruebas JVM + compilación contra stubs de Android (`android.jar`)

```sh
export JAVA_HOME=/ruta/al/jdk
export KOTLIN_HOME=/ruta/a/kotlin
export ANDROID_JAR=/ruta/al/sdk/platforms/android-36.1/android.jar

TEST_DIR=/tmp/test-e2p1 bash experiments/e2p1/tools/test.sh
```

Para validar únicamente la compilación del adaptador SQLite Android contra `android.jar` (sin APK ni pruebas):

```sh
export ANDROID_SDK=/ruta/al/sdk
BUILD_DIR=/tmp/build-persistence bash experiments/e2c2c-persistence/tools/compile-android.sh
```

### C. Pruebas JVM que requieren `PRN_FILE` de referencia

```sh
export JAVA_HOME=/ruta/al/jdk
export KOTLIN_HOME=/ruta/a/kotlin
export PRN_FILE=/ruta/al/e1b.prn

TEST_DIR=/tmp/test-e2c1-real bash experiments/e2c1/tools/test-real.sh
TEST_DIR=/tmp/test-e2c2a bash experiments/e2c2a/tools/test.sh
TEST_DIR=/tmp/test-e2c2c-int bash experiments/e2c2c/tools/test-integration.sh
TEST_DIR=/tmp/test-e2c2c-r2 bash experiments/e2c2c-r2/tools/test.sh
TEST_DIR=/tmp/test-e2d1 bash experiments/e2d1/tools/test.sh
```

### D. Pruebas JVM con SQLite JDBC (host)

```sh
export JAVA_HOME=/ruta/al/jdk
export KOTLIN_HOME=/ruta/a/kotlin
export SQLITE_JDBC=/ruta/a/sqlite-jdbc.jar
export SLF4J_API=/ruta/a/slf4j-api.jar
export PRN_FILE=/ruta/al/e1b.prn

TEST_DIR=/tmp/test-persistence bash experiments/e2c2c-persistence/tools/test.sh
```

Ejecuta `RepositoryTestsKt` y `MemoryProbeKt` sobre `JdbcTestDriver.kt` (no prueba `AndroidSqlDriver.kt` ni el motor SQLite de Android 7).

### E. Pruebas nativas C en host (`e1b`) y utilidades Python (`e2d1`)

- `experiments/e1b/tools/test-host.sh` y `experiments/e1b/tools/test-cleanup.sh` compilan con `gcc` el generador `testpattern` usando `E0_WORK`, `E1A_WORK` y el fixture [l120.pattern](research/e0-evidencia/l120.pattern).
- `experiments/e2d1/tools/test_collect_inventory.py` prueba el script POSIX `collect_inventory.sh`, e importa `r4_inventory.py`, presente en la copia actual.

## 4. Compilación local de APKs diagnósticos

Los scripts `experiments/<etapa>/tools/build.sh` compilan clases con `kotlinc`, generan DEX con `d8`, enlazan recursos con `aapt2`, alinean con `zipalign` y pueden firmar con material local. Los scripts de diagnóstico actual requieren `E2_SIGN_STORE_PASSWORD` y `E2_SIGN_KEY_PASSWORD` mediante entorno; consulte cada script para la ruta de keystore. No guardar valores en Git. La identidad de prueba existente se preserva para el diagnóstico y no es identidad de distribución. No reconstruya ni reinstale para verificar resultados históricos.

## 5. Artefactos integrados vs. artefactos exclusivos de prueba

| Tipo | Ejemplos en el repositorio | Naturaleza y límites |
|---|---|---|
| **Artefactos exclusivos de prueba / diagnóstico** | APKs `e1b-debug.apk`..`e2d1-debug.apk`, `e2d1` instrumentación `test-r1`, JARs JVM (`tests.jar`, `android-classes.jar`), keystores efímeros. | Contienen únicamente la etapa aislada, dobles (`FakeUsbTransport`, `ProfiledFake`, `JdbcTestDriver`) o diagnósticos sin envío; nunca deben tratarse como producto final. |
| **Componentes base para integración futura** | `e2c1/common` (`Core.kt`), `e2c2c-persistence` (`Repository`, `Schema`, `AndroidSqlDriver`), `e2c2c-r1` (`OneShot`, `LifecyclePolicy`), `e2p1` (`PhysicalUsb`, `AndroidPorts`), y la línea `e2p3` en `dev`. | Piezas modulares destinadas a integrarse detrás de una frontera controlada de reserva y custodia antes de habilitar transferencia física o servidor LAN. |
| **Producto integrado (no existente)** | Servidor LAN + recepción de trabajos + Gutenprint + USB físico end-to-end. | **Pendiente:** aún no existe build unificado ni APK de producción. |

## 6. Convenciones de trabajo y evidencias

Mantenga cada etapa en su directorio bajo `experiments/` y los informes en `docs/research/` o junto al experimento. Para clasificación, sanitización, conservación de evidencias históricas y reglas de exclusión Git, siga obligatoriamente la [política de evidencias](EVIDENCIAS.md). No ejecute ADB, simulaciones en dispositivo ni pruebas físicas sin alcance y autorización explícitos.

## 7. Línea E2-P3 y selección focalizada

Authority y Custody requieren `JAVA_HOME`, `KOTLIN_HOME`, `SQLITE_JDBC`, `SLF4J_API` y un `TEST_DIR` inexistente. Por ejemplo:

```sh
TEST_DIR=/tmp/motol120-authority SKIP_MATRIX=1 bash experiments/e2p3/authority/test.sh
TEST_DIR=/tmp/motol120-custody bash experiments/e2p3/custody/test.sh
```

`SKIP_MATRIX=1` omite únicamente la matriz adicional de Authority; no significa que omita todos los demás tests. Para compilar componentes Android sin APK, `experiments/e2p3/android/tools/compile.sh` exige `BUILD_DIR` inexistente, `KOTLIN_HOME`, `JAVA_HOME`, `ANDROID_JAR` y `ANDROID_BUILD_TOOLS`. Use rutas configuradas localmente. Preserve originales y resultados fuera de Git con permisos restringidos; no sobrescriba evidencia histórica. No se ejecutaron estos comandos para el cierre documental.

## Snapshot PUBLICATION-01

Los scripts históricos de firma de esta copia usan `E2_SIGN_STORE_PASSWORD` y `E2_SIGN_KEY_PASSWORD` por entorno, sin valores incorporados. No se reconstruyeron APK al adaptar la firma. Las pruebas que dependen de evidencias locales R4 no son autocontenidas; para publicación deben sustituirse sus entradas por fixtures sintéticos revisados.

## PUBLICATION-02: pruebas host y línea base privada

Las pruebas R4 usan fixtures **sintéticos** bajo `experiments/e2d1/tests/fixtures/r4_synthetic/` y un ejecutor fake:

```sh
cd experiments/e2d1/tools
python3 -B -m unittest -q test_r4_inventory test_r4_live_preflight
```

`run_r4_readonly.py` exige `--baseline-report` y `--config` explícitos además de `--serial`, `--android-sdk` y `--evidence`; la configuración JSON privada debe contener todas las expectativas de `R4Config` salvo `serial`, incluidos los objetos completos `app` y `test` con los campos de `PackageExpectation`. No subir configuración, línea base, evidencias ni identidades reales. Los valores predeterminados de `R4Config` son sintéticos para pruebas host, no observaciones ni configuración apta para dispositivo; el runner requiere configuración explícita. El hash y longitud de la línea base se verifican antes del primer probe. Toda ejecución ADB requiere autorización independiente.

Los 12 scripts de firma modificados requieren ambas variables `E2_SIGN_STORE_PASSWORD` y `E2_SIGN_KEY_PASSWORD`; para instrumentation use las mismas credenciales que el keystore de prueba correspondiente. Se comprobó el rechazo de cada variable ausente y se compiló E2A con credenciales/keystore efímeros; las otras once recetas solo recibieron comprobación estática de sintaxis y variables, no build completa. La prueba de firma no autoriza publicar o instalar APK.
