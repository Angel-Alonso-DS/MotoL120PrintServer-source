# Arquitectura técnica

Los componentes son experimentos separados, no un servidor de producción. Sus resultados y procedencia se mantienen en [validación](VALIDACION.md).

```mermaid
flowchart LR
 A[Fuente o patrón] --> B[Gutenprint ESC/P2]
 B --> C[PRN]
 C --> D[Custody: snapshot validado]
 D --> E[Authority: autorización ligada al trabajo]
 E --> F[RESERVED persistido]
 F --> G[STARTED persistido]
 G --> H[TransferController]
 H --> I[Transporte fake]
 H -. futura frontera física .-> J[USB y papel]
 K[Cliente y servidor LAN futuros] -.-> C
```

Gutenprint transforma raster en PRN. Custody comprueba longitud y SHA-256 y entrega copia privada; Authority vincula trabajo, autorización, snapshot y modalidad. Las transiciones `AUTHORIZED`, `RESERVED`, `STARTED`, `COMPLETED` y `UNCERTAIN` registran decisiones y resultados; `STARTED` no prueba envío. La reserva y el inicio preceden a la capacidad de ejecución. Una recuperación parcial no autoriza reanudar automáticamente. Los commits de archivos SQLite distintos no son atómicos entre sí.

[TransferController](../experiments/e2c1) procesa bloques y escrituras parciales, cancelación y limpieza. [E2-P3](../experiments/e2p3) contiene Authority, Custody y adaptadores Android; [E2-P3.3](../experiments/e2p33) es diagnóstico fake independiente. [E2-P1](../experiments/e2p1) explora un backend físico separado y [E2-P2](../experiments/e2p2) diagnosticó USB sin envío. La integración física futura debe encapsular el backend, exigir consentimiento por trabajo, permiso e identidad de conexión y prevenir acceso que eluda la autoridad. VID/PID por sí solos no identifican una conexión única.

Las bases independientes no dan exclusividad entre aplicaciones. El contador de extremo ofrecido no equivale necesariamente a lecturas independientes; no hay contador durable separado de bytes ofrecidos en la versión validada. Un USB exitoso no acredita papel, impresión exactamente una vez ni resistencia a pérdida de energía. [Estado](ESTADO.md) define el alcance GO/NO-GO.
