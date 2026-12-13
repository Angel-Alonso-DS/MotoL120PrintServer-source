# Continuidad técnica

Punto de entrada: [estado](ESTADO.md), [validación](VALIDACION.md), [arquitectura](ARQUITECTURA.md) y [experimentos](../experiments/README.md). El objetivo es explorar Gutenprint → Custody → Authority → TransferController para una futura impresora LAN. El cierre simulado B8 y sus fuentes están en validación. La reserva E2-D1 permanece consumida.

Resumen de E2-P4: A, consentimiento humano y autoridad durable, probados con mocks ([resultados](../experiments/e2p4/E2-P4-A-RESULTADOS.md)); B, backend USB Android detrás de esa autoridad ([resultados](../experiments/e2p4/E2-P4-B-RESULTADOS.md)); C, ensayo en Android 7 con 0 bytes del trabajo, PASS ([resultados](../experiments/e2p4/E2-P4-C-RESULTADOS.md)); D, primera impresión física a color, PASS ([resultados](../experiments/e2p4/E2-P4-D-RESULTADOS.md)).

Decisiones: mantener separadas simulación y ruta física; no reanudar automáticamente estados inciertos; permiso USB no sustituye consentimiento; bases distintas no tienen commit conjunto atómico; no confundir bytes aceptados con papel. No repetir B0–B7 ni usar el dispositivo para reparar documentación. Conservar evidencia y firma diagnóstica privadas; no usar dicha identidad para distribución. Véanse [evidencias](EVIDENCIAS.md) y [seguridad](../SECURITY.md).

Siguiente etapa: diseño del servidor LAN. Toda nueva transmisión física requiere autorización expresa.

Print Bridge (com.goodapps.printbridge) permanece desactivada por decisión del usuario; no reactivarla sin indicación expresa.

Publicación: solo mediante merge squash a `main`, sin subir las ramas de trabajo (`fff863b` contiene la huella de un certificado temporal, retirada en `15d7704`).

Duda abierta: las comprobaciones negativas con `rg -q` de `experiments/e2p3/android/tools/compile.sh` y `experiments/e2p3/authority/test.sh` pasan en silencio si falta `rg`. Hay que verificar el entorno de los PASS históricos de E2-P3 y corregirlo en una tarea separada.

## Continuidad del snapshot PUBLICATION-02

Los fixtures R4 incluidos son sintéticos y sus 31 pruebas host pasaron sin ADB. El runner exige configuración y línea base privadas explícitas. E2A se construyó en almacenamiento temporal con firma efímera; no es un release. El desarrollador confirmó la titularidad del código propio y aprobó GPL-3.0-or-later; se mantienen los avisos y términos de terceros. La distribución de APK requiere autorización y revisión separadas. Véase `PUBLICATION-02-RESULTADOS.md` en el paquete de preparación y [avisos de terceros](../THIRD_PARTY_NOTICES.md).
