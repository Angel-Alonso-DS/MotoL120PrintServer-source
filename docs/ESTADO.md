# Estado y roadmap

Fuente de verdad del estado; para resultados y procedencia véase [validación](VALIDACION.md). B8 cierra B0–B7 con PASS acotado a simulación Android, tras la corrección B1-R1/R2. E2-P4-A fue propuesto: no se encontró implementación ni resultado verificable. La interfaz B5 no actualizó automáticamente el mensaje terminal; consulta durable sí lo mostró.

**GO:** preparar diseño e integración física controlada mediante mocks. **NO-GO:** transmisión física, impresión, distribución de APK y afirmaciones de producto LAN. La reserva E2-D1 continúa consumida; no restablecerla ni borrar evidencias o datos para repetir escenarios. La aceptación USB no prueba papel y no hay garantía de impresión exactamente una vez.

Prioridades posteriores: (1) E2-P4-A, consentimiento y frontera de autoridad con pruebas host de rechazo; (2) encapsular backend físico y revalidar identidad/permiso; (3) diagnóstico físico sin envío con autorización separada; (4) solo tras gates y autorización específicos, eventual transferencia y evaluación de papel/color; (5) diseñar servidor LAN, recepción, cola durable, seguridad y clientes Android/Linux/Windows/web. Los estados inciertos no se reintentan automáticamente. El código propio usa GPL-3.0-or-later y se conservan los avisos de terceros; distribuir APK requiere una revisión y autorización propias.
