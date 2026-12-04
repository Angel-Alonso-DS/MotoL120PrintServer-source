# Validación y procedencia

Resultados históricos acotados; no se repitieron para el cierre documental. Las capturas y bases operativas son [evidencia exclusivamente local](EVIDENCIAS.md). Informes posteriores prevalecen sobre encabezados provisionales sin borrar la cronología.

| Etapa | Resultado y límite | Fuente |
|---|---|---|
| E0 | PRN sintético host determinista, 1.674.316 bytes, SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`; no papel | [E0](research/e0-gutenprint-l120-resultado.md) |
| E1-A/B | Cross-build ARMv7/API24 y generación JNI Android coincidente con host; no impresión | [Resultados](RESULTADOS.md) |
| E2 | Integridad y transporte fake; E2-D1 R8: 205 escrituras, 1.674.316 bytes y reserva consumida; cierre parcial | [Resultados](RESULTADOS.md) |
| E3/E4 | Diagnósticos SQLite y coordinación simulada; no producto integrado | [Experimentos](../experiments/README.md) |
| E2-P1 | 37 pruebas host y compilación contra stubs; no demuestra transporte físico | [Informe](../experiments/e2p1/E2-P1-IMPLEMENTACION-RESULTADOS.md) |
| E2-P2 | Diagnóstico físico sin envío comunicado; no prueba impresión | [Informe](../experiments/e2p2/E2-P2-DIAGNOSTICO-RESULTADOS.md) |
| E2-P3.1/P3.2 | Authority SQLite y Custody, flujo integrado simulado y pruebas host; límites por variante | [P3.1](../experiments/e2p3/E2-P3.1-RESULTADOS.md), [P3.2](../experiments/e2p3/E2-P3.2-RESULTADOS.md) |
| B0 | Instalación e identidad del diagnóstico fake verificadas | [B0](../experiments/e2p33/E2-P3.3-B0-RESULTADOS.md) |
| B1/R1/R2 | Inicialización bloqueada por `android_metadata`; corrección admite metadata esperada y bloquea esquemas incompatibles. Actualización preservó bases; snapshot de referencia importado y recuperado en API24 | [B1](../experiments/e2p33/E2-P3.3-B1-RESULTADOS.md), [R1](../experiments/e2p33/E2-P3.3-B1-R1-RESULTADOS.md), [R2](../experiments/e2p33/E2-P3.3-B1-R2-RESULTADOS.md) |
| B2–B5 | Referencia, duplicado secuencial, duplicado concurrente y recreación: cuatro `COMPLETED`; una apertura fake y 103 escrituras por escenario completado. Duplicados rechazados; B5 conserva incidencia UX: la pantalla no actualizó automáticamente el resultado | [B2–B5](../experiments/e2p33/E2-P3.3-B2-B5-RESULTADOS.md), [B8](../experiments/e2p33/E2-P3.3-B8-RESULTADOS.md) |
| B6/B7 | Dos muertes reales de proceso: `RESERVED` y `STARTED` respectivamente, antes de abrir fake; estados conservados, sin apertura ni intento observado | [B6](../experiments/e2p33/E2-P3.3-B6-RESULTADOS.md), [B7](../experiments/e2p33/E2-P3.3-B7-RESULTADOS.md), [B8](../experiments/e2p33/E2-P3.3-B8-RESULTADOS.md) |
| B8 | Consolidación simulada PASS; GO solo para preparar integración física controlada | [B8](../experiments/e2p33/E2-P3.3-B8-RESULTADOS.md) |

B8 corroboró 1.674.316 bytes leídos y aceptados en cada uno de los cuatro escenarios; la cifra de bytes ofrecidos fue comunicada por el usuario y no tiene contador durable independiente. Las lecturas separadas de bases y journals no constituyen una instantánea transaccional; se descartó una extracción errónea de WAL/SHM. B6/B7 no prueban rechazo de una solicitud explícita posterior en Android, ni interrupción tras bytes físicos. No se ha validado impresión física, exactly-once, resistencia a pérdida de energía ni atomicidad entre archivos. La observación de un BLOB concreto no garantiza todos los tamaños de CursorWindow.
