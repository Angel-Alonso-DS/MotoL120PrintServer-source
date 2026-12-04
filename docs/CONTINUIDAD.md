# Continuidad técnica

Punto de entrada: [estado](ESTADO.md), [validación](VALIDACION.md), [arquitectura](ARQUITECTURA.md) y [experimentos](../experiments/README.md). El objetivo es explorar Gutenprint → Custody → Authority → TransferController para una futura impresora LAN; hoy la ruta Android validada es simulada. El cierre confirmado B8 y sus fuentes están en validación; no asumir que E2-P4-A se ejecutó. La reserva E2-D1 permanece consumida.

Decisiones: mantener separadas simulación y ruta física; no reanudar automáticamente estados inciertos; permiso USB no sustituye consentimiento; bases distintas no tienen commit conjunto atómico; no confundir bytes aceptados con papel. No repetir B0–B7 ni usar el dispositivo para reparar documentación. Conservar evidencia y firma diagnóstica privadas; no usar dicha identidad para distribución. Véanse [evidencias](EVIDENCIAS.md) y [seguridad](../SECURITY.md).

Siguiente tarea de ingeniería, bajo autorización propia: diseñar E2-P4-A con mocks, sin APK físico operable. Cubrir ausencia de consentimiento o permiso, modo simulado, cambio de snapshot/perfil, sustitución o desconexión, confirmación duplicada, pérdida de permiso, fallo de persistencia antes de apertura y solicitud explícita tras recuperación `RESERVED`/`STARTED`; exigir cero aperturas cuando fallen precondiciones y compilar contra API24. Revisar el estado Git y las fuentes actuales antes de implementar. El diagnóstico físico, envío e impresión requieren gates y autorización posteriores.

## Continuidad del snapshot PUBLICATION-02

Los fixtures R4 incluidos son sintéticos y sus 31 pruebas host pasaron sin ADB. El runner exige configuración y línea base privadas explícitas. E2A se construyó en almacenamiento temporal con firma efímera; no es un release. El desarrollador confirmó la titularidad del código propio y aprobó GPL-3.0-or-later; se mantienen los avisos y términos de terceros. La distribución de APK requiere autorización y revisión separadas. Véase `PUBLICATION-02-RESULTADOS.md` en el paquete de preparación y [avisos de terceros](../THIRD_PARTY_NOTICES.md).
