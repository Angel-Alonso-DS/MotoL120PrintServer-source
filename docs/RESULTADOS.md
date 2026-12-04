# Resultados experimentales consolidados

Este resumen conserva los resultados y límites relevantes sin reproducir registros operativos ni depender de artefactos o evidencias locales excluidos de Git. Los informes históricos originales se conservan localmente; los documentos de E0 y E1 ya versionados también forman parte del historial existente.

| Etapa | Resultado y entorno | Alcance y límites |
|---|---|---|
| E0 | Gutenprint 5.3.5 en host NixOS generó dos veces el mismo PRN de 1.674.316 bytes para `escp2-l120`. | Patrón sintético; el analizador del mismo proyecto identificó raster de varios canales. No demuestra impresión ni color en papel. |
| E1-A | Biblioteca Gutenprint compilada e inspeccionada para ARMv7/API 24 con NDK r30. | Inspección estática; no demuestra ejecución Android por sí sola. |
| E1-B | Integración JNI experimental en Moto G (4), API 24: dos PRN iguales a la referencia host. | Patrón sintético y dos ejecuciones, no cobertura general ni impresión. Las muestras de memoria no son pico. |
| E2-B | Diagnóstico USB Host sin envío, según resultados comunicados por el usuario. | No se conservan el diagnóstico exportado ni el informe físico original; no valida transferencia ni el backend E2-P1. |
| E2-C1 | Contrato de transporte, controlador y dobles con pruebas host; backend físico separado. | Las pruebas simuladas no validan la impresora ni el comportamiento USB Android. |
| E2-D1 R7.1 | `LifecycleInstrumentation` R1: PASS en Android; nueva Activity reanudada, permiso simulado y ningún fake run. | Antes de reservar; no demuestra muerte de proceso ni recreación durante un trabajo. |
| E2-D1 R8 | `PARCIAL_LENTO`: PASS simulado, 1.674.316 bytes, 205 escrituras, 52,525 s de duración persistida, comparación byte a byte satisfactoria, `fakeRuns=1`, reserva consumida, `release=1`, `close=1`. | Las 204 escrituras parciales se infieren del perfil y código; no se midieron individualmente. No se usó USB físico. |
| E2-D1 R9 | Cierre parcial de la ruta simulada. | Pendientes rechazo de duplicados, lifecycle durante y después, fallos, cancelación y recuperación por muerte en Android. |
| E2-P1 | 37 pruebas host PASS; regresión E2-C1 y siete comprobaciones de integridad PASS. Adaptador compilado contra stubs del SDK. | Sin APK, ejecución Android ni hardware en esta etapa. Duplicados, durabilidad, recuperación y permiso reales quedan pendientes. |
| E2-P2 | 23 comprobaciones host PASS; diagnóstico físico sin envío PASS según resultados comunicados por el usuario. | APK instalado y reserva verificados por ADB; capturas originales no disponibles aquí y close no prueba el estado interno del kernel. [Informe](../experiments/e2p2/E2-P2-DIAGNOSTICO-RESULTADOS.md). |
| E2-P3 | Prototipo host solo simulado: cinco escenarios PASS; regresiones E2-P1 y E2-C1 PASS. | Integración física y variante Android sin completar; NO-GO. [Informe](../experiments/e2p3/E2-P3-IMPLEMENTACION-RESULTADOS.md). |
| E2-P3.1 | Autoridad SQLite aislada probada con conexiones y procesos host independientes. | Solo fake; integración física, snapshot entre procesos y validación Android pendientes. [Informe](../experiments/e2p3/E2-P3.1-RESULTADOS.md). |
| E2-P3.2 | Prueba host de custodia aislada PASS; regresiones E2-P3.1 y E2-P3 PASS. | Sin integración controlada ni pruebas de transporte; NO-GO. [Informe](../experiments/e2p3/E2-P3.2-RESULTADOS.md). |
| E2-P3.2-R2 | Pruebas host del flujo simulado ante commits ambiguos, fallo terminal y concurrencia PASS. | Backend físico, contadores y adaptador Android pendientes; NO-GO. [Informe](../experiments/e2p3/E2-P3.2-R2-RESULTADOS.md). |

Las pruebas pertenecen a etapas y entornos distintos y sus totales no se suman. El éxito de `bulkTransfer` no confirma papel; enviar un PRN puede imprimir inmediatamente. La integración debe impedir eludir la reserva antes de transferir, y no se ha demostrado exactly-once. Consulte [validación](VALIDACION.md) y [arquitectura](ARQUITECTURA.md).
