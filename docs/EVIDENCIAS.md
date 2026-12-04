# Política de conservación, trazabilidad y publicación de evidencias

Este documento define cómo se clasifican, conservan, sanitizan y publican las evidencias y artefactos generados durante el desarrollo experimental de `MotoL120PrintServer`. Su objetivo es preservar la integridad técnica y la reproducibilidad sin exponer binarios innecesarios, credenciales ni datos operativos locales en el repositorio Git público.

## 1. Categorías de evidencias y artefactos

| Categoría | Descripción y ejemplos | Seguimiento en Git |
|---|---|---|
| **Evidencias reproducibles y publicables** | Fixtures de entrada necesarios para scripts, metadatos estáticos de toolchain sin datos locales y scripts de auditoría o verificación (`docs/research/e0-evidencia/l120.pattern`, `experiments/*/tools/audit-*.py`). | **Permitido** (si no contiene datos locales ni binarios). |
| **Informes técnicos consolidados** | Documentación de estado, arquitectura, validación y reportes técnicos por etapa (`docs/*.md`, `docs/research/*.md`, `experiments/*/*.md`). | **Permitido**, previa revisión y sanitización de datos operativos. |
| **Evidencias crudas de conservación local** | Capturas ADB, inventarios JSON/XML de dispositivo, volcados `dexdump`, logs de compilación `autoconf`/`make` y registros de sesión física (`docs/research/*-evidencia/*`, `experiments/*/evidencias/`, `experiments/*/evidencia-*/`, `experiments/e2p2/evidencias-e2p2-fisico/`, `e2c15-moto-informe.txt`). | **Excluido** (conservación local fuera de Git). |
| **Información operativa que requiere sanitización** | Direcciones IP y puertos ADB locales, rutas absolutas de usuario (`/home/<usuario>/...`), rutas y hashes NAR locales del store de Nix, inventarios de aplicaciones/UIDs/usuarios del teléfono y huellas/CN de certificados locales de prueba. | **No publicar sin sanitizar**. |
| **Binarios generados** | APKs de diagnóstico, bibliotecas nativas de compilación local, objetos intermedios, archivos DEX/JAR de prueba/build y salidas PRN generadas (`*.apk`, `*.dex`, `*.class`, `*.o`, `*.prn`, `/experiments/*/artifacts/*`, `/experiments/*/build/`, `/experiments/**/lib/`, `/experiments/**/tests.jar`). | **Excluido** (documentar SHA-256 y tamaño en informes; se permiten `README.md` y `*.sha256` en `artifacts/`, y JARs/SOs de dependencias fuera de esas rutas). |
| **Credenciales y material privado** | Keystores, claves privadas (`*.keystore`, `*.jks`, `*.p12`, `*.pfx`, `*-key.pem`, `*private*.key`, `/secrets/`), bases de datos generadas en pruebas/ejecución (`*.db*`, `*.sqlite*`, salvo fixtures explícitos en `tests/fixtures/`) y notas privadas (`docs/research/E2C2-MEMORIA-PRIVADA.md`). | **Prohibido en Git** (ni rastreado ni en historial público). |

## 2. Criterios de conservación y trazabilidad

1. **Inmutabilidad de la evidencia original:** Ninguna evidencia cruda histórica debe editarse ni eliminarse para repetir pruebas o ajustar resultados. Tampoco deben restablecerse estados persistidos ni reservas consumidas en dispositivo (por ejemplo, la reserva de `E2-D1`).
2. **Integridad verificable sin binarios:** Los binarios y salidas PRN no se versionan en Git; en su lugar, el informe correspondiente debe registrar:
   - Identificador de etapa, fecha y entorno exacto (host, simulación, compilación contra *stubs* o dispositivo físico).
   - Tamaño en bytes y huella `SHA-256` del artefacto o salida evaluada.
   - Alcance y limitaciones observadas (sin inferir validación física desde pruebas host o simuladas).
3. **Separación de rutas:**
   - Los informes consolidados (`docs/*.md`) no deben incluir enlaces relativos a carpetas locales excluidas por `.gitignore`.
   - Los scripts reproducibles y fixtures (como `l120.pattern`) deben permanecer fuera de reglas de exclusión para no romper la ejecución de pruebas (`experiments/e1b/tools/`).
4. **Distinción entre evidencia original y evidencia sanitizada:**
   - La **evidencia original** permanece intacta en su directorio local excluido de Git (`*-evidencia/`, `evidencias/`, `evidencia-*/`).
   - La **evidencia sanitizada** o extracto publicable debe identificarse explícitamente como versión redactada/sanitizada en el informe o documento derivado, indicando qué campos operativos fueron sustituidos.
   - La sanitización nunca debe alterar métricas técnicas ni hechos observables (bytes escritos, códigos de retorno, estados persistidos, hashes `SHA-256` del PRN o del APK analizado, ni mensajes de error relevantes para reproducir fallos).

## 3. Criterios de sanitización y publicación

Antes de incorporar un informe al historial destinado a publicación o de abrir el repositorio:

- **Sustituir identificadores de máquina y red:** Reemplazar direcciones IP privadas, puertos ADB, números de serie de dispositivo y rutas `/home/<usuario>/...` por marcadores genéricos (`<SERIAL_ADB>`, `<RUTA_LOCAL>`, `<ANDROID_SDK>`).
- **Omitir inventario ajeno al proyecto:** No incluir listas de paquetes de terceros, UIDs o perfiles de usuario del dispositivo físico salvo el identificador propio del experimento cuando sea estrictamente necesario para la trazabilidad.
- **Parametrizar herramientas:** Las rutas locales en scripts (`ANDROID_SDK`, `ANDROID_NDK`, `KOTLIN_HOME`, `JAVA_HOME`, `SQLITE_JDBC`, `SLF4J_API`) deben recibirse mediante variables de entorno, nunca como rutas absolutas de una máquina concreta.
- **Limpieza de índice e historial:** Cualquier binario, log operativo o evidencia cruda que haya quedado rastreado en commits anteriores debe retirarse del índice de Git (conservando la copia local si sigue siendo necesaria) y evaluarse para saneamiento de historial antes de la publicación inicial del repositorio.

## 4. Estado histórico y disponibilidad

Los informes B0–B8 son fuentes versionables tras revisión; sus capturas, bases, journals, logs y directorios de evidencia mencionados son **exclusivamente locales** y no están garantizados en otro checkout. Algunos archivos históricos ya rastreados coinciden con reglas de exclusión, incluidos APK y evidencia: `.gitignore` no elimina contenido del historial. No retirarlos ni reescribir historia sin autorización. El historial requiere auditoría completa antes de cualquier publicación, incluso a un remoto privado. La firma de prueba y los respaldos permanecen privados.
