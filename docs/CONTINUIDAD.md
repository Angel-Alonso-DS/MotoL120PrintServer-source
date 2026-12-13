# Continuidad técnica

Punto de entrada: [estado](ESTADO.md), [validación](VALIDACION.md), [arquitectura](ARQUITECTURA.md) y [experimentos](../experiments/README.md). El objetivo es explorar Gutenprint → Custody → Authority → TransferController para una futura impresora LAN; hoy la ruta Android validada es simulada. El cierre confirmado B8 y sus fuentes están en validación; E2-P4-A se implementó y probó después solo con mocks ([resultados](../experiments/e2p4/E2-P4-A-RESULTADOS.md)). La reserva E2-D1 permanece consumida.

Decisiones: mantener separadas simulación y ruta física; no reanudar automáticamente estados inciertos; permiso USB no sustituye consentimiento; bases distintas no tienen commit conjunto atómico; no confundir bytes aceptados con papel. No repetir B0–B7 ni usar el dispositivo para reparar documentación. Conservar evidencia y firma diagnóstica privadas; no usar dicha identidad para distribución. Véanse [evidencias](EVIDENCIAS.md) y [seguridad](../SECURITY.md).

Siguiente tarea, bajo autorización propia: E2-P4-B, componer `AndroidUsbPort` dentro de `PhysicalAuthority`, con un reloj basado en `SystemClock.elapsedRealtimeNanos` (`System.nanoTime` no avanza en suspensión profunda) y cierre del acceso público a `PhysicalUsbTransport`; sin APK operable, sin hardware, sin envío. El diagnóstico físico, envío e impresión requieren gates y autorización posteriores.

## Continuidad del snapshot PUBLICATION-02

Los fixtures R4 incluidos son sintéticos y sus 31 pruebas host pasaron sin ADB. El runner exige configuración y línea base privadas explícitas. E2A se construyó en almacenamiento temporal con firma efímera; no es un release. El desarrollador confirmó la titularidad del código propio y aprobó GPL-3.0-or-later; se mantienen los avisos y términos de terceros. La distribución de APK requiere autorización y revisión separadas. Véase `PUBLICATION-02-RESULTADOS.md` en el paquete de preparación y [avisos de terceros](../THIRD_PARTY_NOTICES.md).
