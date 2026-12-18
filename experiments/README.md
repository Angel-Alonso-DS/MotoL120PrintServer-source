# Índice de experimentos

Son etapas independientes, no un build global. La [validación](../docs/VALIDACION.md) conserva resultados y procedencia; la [guía de desarrollo](../docs/DESARROLLO.md) contiene comandos host y requisitos.

| Directorio | Propósito y estado |
|---|---|
| [e1b](e1b) | Integración JNI Gutenprint y generación Android histórica. |
| [e2a](e2a), [e2b](e2b) | Diagnósticos USB y permiso, sin envío. |
| [e2c1](e2c1), [e2c15](e2c15), [e2c2a](e2c2a) | Controlador, fake, snapshot e interfaz USB. |
| [e2c2c](e2c2c), [e2c2c-r1](e2c2c-r1), [e2c2c-r2](e2c2c-r2) | Simulación, reserva y lifecycle. |
| [e2c2c-persistence](e2c2c-persistence) | Esquema y drivers SQLite host/Android. |
| [e2d1](e2d1), [e2d1b](e2d1b) | Simulación y diagnóstico de instalación; reserva histórica consumida. |
| [e2p1](e2p1), [e2p2](e2p2) | Backend físico aislado probado en host; diagnóstico físico sin envío. |
| [e2p3](e2p3) | Authority, Custody y ruta integrada simulada. |
| [e2p33](e2p33) | Diagnóstico Android fake; B8 cierra B0–B7. |
| [e2p4](e2p4) | Consentimiento humano y autoridad durable para el backend físico (A, mocks) y backend USB Android (B). C: [ensayo sin envío](e2p4/E2-P4-C-RESULTADOS.md) en Android 7, PASS (0 bytes del trabajo). D: [primera impresión física a color](e2p4/E2-P4-D-RESULTADOS.md), PASS; una sola impresión con APK diagnóstico, sin servidor LAN. |
| [e3a-diagnostic](e3a-diagnostic), [e3a-sqliteprobe](e3a-sqliteprobe), [e3b-diagnostic](e3b-diagnostic), [e4-sim](e4-sim) | Diagnósticos de SQLite y coordinación simulada. |
| [e5a](e5a) | E5 = servidor LAN (decisiones: cliente navegador, imágenes, HTTP con token de emparejamiento, sin aprobación por trabajo para clientes emparejados, `UNCERTAIN` detiene la cola y sesiones con batería). E5-A: [imagen a PRN](e5a/E5-A-RESULTADOS.md) en host, sin impresión. |
| [e5b](e5b) | E5-B: [cola durable, custodia en archivo y clientes emparejados](e5b/E5-B-RESULTADOS.md), solo host con mocks. |
| [e5c](e5c) | E5-C1: [servidor HTTP, emparejamiento, render y biblioteca ARMv7](e5c/E5-C1-RESULTADOS.md), solo host y cross-build. E5-C2: [app de sesión LAN y ensayo sin envío](e5c/E5-C2-RESULTADOS.md), PASS en dispositivo. E5-D: [impresión real por la LAN](e5c/E5-D-RESULTADOS.md), PASS en dispositivo (una foto). E5-E: [margen superior mínimo de 8,5 pt en el render](e5c/E5-E-RESULTADOS.md), PASS en dispositivo (margen de unos 3 mm en papel); franjas y EXIF 6 pendientes. |

E0 y E1-A están en [investigación](../docs/research/). Para pruebas host, `bash experiments/e2p3/authority/test.sh`, `bash experiments/e2p3/custody/test.sh` y `bash experiments/e2p1/tools/test.sh` requieren las variables y dependencias de cada script; revise [desarrollo](../docs/DESARROLLO.md) antes de ejecutarlos. `experiments/e2p33/tools/build.sh` construye APK diagnóstico firmado y requiere configuración privada: no reconstruir para comprobar resultados históricos.
