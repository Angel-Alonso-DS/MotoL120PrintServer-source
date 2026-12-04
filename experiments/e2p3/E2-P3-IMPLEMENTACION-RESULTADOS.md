# E2-P3 — Resultado parcial de implementación

**NO-GO para preparar una validación Android de la integración física.** Existe un prototipo host exclusivamente simulado; la integración solicitada no está terminada. No se ejecutó ADB, se instaló ningún APK ni se accedió a hardware.

## Componentes revisados y reutilizados

El prototipo usa directamente `Repository`, `ValidatedSnapshot` y el driver JDBC de prueba de E2-C2C persistence. La base existente valida longitud, SHA-256 y fragmentos, reserva con transición SQLite, registra inicio antes de la ejecución y bloquea la recuperación de `RESERVED` y `STARTED` como incierta. Su esquema declara `SIMULATION_ONLY`: no debe tratarse como autorización física. Se revisaron E2-P1/P2, E2-C1, OneShot, JobEngine, LifecyclePolicy, E3 y E4; E4 demuestra un patrón previo de coordinación simulada. E2-P1 expone públicamente su constructor físico y escritura, por lo que no es una frontera de autorización.

## Prototipo implementado

`src/org/motoprint/e2p3/SimulatedCoordinator.kt` compara confirmación, trabajo, snapshot, perfil y dispositivo simulado; vuelve a calcular longitud y hash; consume una puerta por instancia; reserva y registra inicio en el repositorio antes de incrementar el contador de apertura falsa; registra progreso y resultado. Solo existe un contador simulado fijo, sin USB, factory de transporte ni datos enviados. Ante excepción informa bloqueo o incertidumbre y no reintenta.

La autoridad persistente usada es el repositorio existente; su modelo es `PREPARED → RESERVED → STARTED → COMPLETED/UNCERTAIN`, con recuperación de reserva o inicio interrumpidos como inciertos. El prototipo no persiste todavía el vínculo completo trabajo/snapshot/perfil/dispositivo, ni integra un transporte físico cerrado a callers; su puerta volátil no demuestra exclusividad global. Por tanto **no demuestra que sea imposible eludir la reserva en una aplicación física**.

## Pruebas locales

La suite E2-P3 compila y ejecuta cinco escenarios host con SQLite JDBC: éxito y duplicado secuencial, comparación de confirmación incorrecta, duplicado concurrente en una instancia, recuperación simulada después de reserva e inicio, y commit ambiguo después de reservar. En los rechazos comprobados no se incrementa la apertura falsa. Resultado: **5 escenarios PASS**. No equivale a probar un transporte físico o una aplicación Android.

Regresiones: E2-P1 37 pruebas host PASS y adaptador compilado contra stubs; suite E2-C1 PASS. SQLite JDBC emitió avisos de SLF4J sin proveedor y acceso nativo con JDK 25. No se repitieron las 23 comprobaciones E2-P2.

## Pendiente y limitaciones

Faltan la adaptación segura y explícita de la autoridad SQLite para ejecución física, persistir y validar atómicamente el vínculo completo de autorización, cerrar constructores/factories/escritura del adaptador físico y demostrar concurrencia entre instancias y procesos. También faltan los escenarios de snapshot alterado en almacenamiento, permiso, errores parciales, timeout, desconexión, cancelación, release/close, fallo de persistencia terminal y ausencia de reintentos para cada fallo. No se afirman garantías exactly-once.

No se ha preparado una nueva variante Android E2-P3 ni se ha ejecutado validación Android. La futura variante debe aislar su base y package de E2-D1, incluir únicamente transporte fake y escenarios independientes de duplicados y muerte real de proceso tras reserva e inicio; al recuperar un estado incierto debe comprobar cero aperturas nuevas. Antes de imprimir se requieren integración, pruebas completas, validación Android aislada y evaluación/autorización separadas de transferencia física. No restablecer la reserva E2-D1.
