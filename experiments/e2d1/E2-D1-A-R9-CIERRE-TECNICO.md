# E2-D1-A-R9 — Cierre técnico y transición a USB

## Matriz de requisitos

El carácter bloqueante se refiere al **cierre integral Android E2-D1 y a la seguridad de una futura prueba física**; ningún punto pendiente bloquea comenzar implementación local aislada.

| Requisito original | Implementación y evidencia | Estado | Bloqueante / justificación |
|---|---|---|---|
| Integridad del PRN | `JobEngine.importFile` y `TransferController` validan tamaño y SHA-256; R8 observó importación, copia privada y salida fake con hash esperado y comparación byte a byte. | VALIDADO | No para ruta simulada observada; no prueba integridad de salida física. |
| Importación en API 24 | Selector de documentos y copia privada; R8 registró `PREPARADO` y verificó el archivo. | VALIDADO | No para el caso de referencia; entradas inválidas y fallos Android no quedan cubiertos por ese caso. |
| Escrituras parciales | `TransferController` avanza por bytes aceptados; R8 observó 205 llamadas, todos los bytes e igualdad de salida. Las 204 llamadas parciales son inferencia del perfil y código, no medición individual. | PARCIAL | No para desarrollar; sí demostrar comportamiento del backend real y retorno de error antes de impresión. |
| Permiso simulado | `SimulatedPermission`, R7.1: conceder/denegar y conservación al recrear; host cubre la variable. | PARCIAL | La denegación integrada tras importar y la no ejecución antes de confirmación no quedaron demostradas como escenario Android completo. Permiso USB real está pendiente. |
| Lifecycle de Activity | R7.1 observó nueva instancia reanudada antes de la reserva. | PARCIAL | Faltan recreaciones durante trabajo y tras resultado, exigidas por el protocolo Android; bloquea cierre integral. |
| Persistencia de reserva | `OneShot`/`SharedPreferences.commit` antes del worker; R8 observó `used=true` y un fake run tras éxito. | PARCIAL | No demuestra recuperación tras muerte o commit ambiguo; bloquea cierre integral y confiar en recuperación física. |
| Rechazo de duplicados | `OneShot` y gate en `JobEngine`; pruebas host lógicas, R8 observó una sola ejecución y reserva consumida. | PARCIAL | **Bloqueante:** no se probó que una segunda confirmación sea efectivamente rechazada en Android. Reserva consumida no basta como prueba. |
| Errores e interrupciones | Suites JVM/fake existentes cubren error, desconexión, cancelación y fallo de persistencia; política `recoverState` revisada. | PARCIAL | **Bloqueante:** faltan escenarios Android independientes, cancelación real y muerte tras reserva y tras inicio con PID y recuperación observados; no inferirlos de host. |
| Liberación y cierre | R8 registró `release=1` y `close=1` del fake en éxito; controlador cierra en `finally`. | PARCIAL | El éxito fake queda validado; faltan fallos de limpieza/desconexión y recursos USB reales. |
| Memoria y diagnóstico | R8 registra duración y heap Java muestreado; informe best effort. | PARCIAL | No es pico real ni cubre memoria nativa; completar evaluación Android requerida para cierre integral. No bloquea programación local. |

## Veredicto y bloqueantes

**Cierre parcial de la ruta simulada exitosa; NO-GO para declarar E2-D1 completamente validada en Android.** R7.1 valida recreación previa a reserva; R8 valida una transferencia simulada y conservación del resultado. El protocolo original exige además rechazo de duplicado, recreación durante/después, errores, desconexión, cancelación y muerte real en dos puntos con estados independientes. La reserva actual está consumida: no borrarla ni reinstalar para fabricar esos escenarios. Su aislamiento y autorización deben resolverse por separado.

Para avanzar a **código local**, no hay bloqueante técnico identificado. Antes de confiar en una primera operación física son bloqueantes los tests y revisión del backend real, comportamiento seguro ante denegación/errores/desconexión y limpieza, decisión verificable de no repetir tras resultado incierto, y una evaluación explícita de las brechas de reserva/duplicado y recuperación Android. El permiso USB y la aceptación real de bytes no se han validado; no se garantiza resultado en papel ni recuperación ante pérdida de energía.

## Componentes reutilizables

| Componente | Decisión |
|---|---|
| E2-B `Diagnostic.kt` y Activity USB | Reutilizar criterios de selección de descriptor y flujo diagnóstico de permiso/open/claim/release/close; adaptar a un componente de permisos desacoplado. E2-B no envía bytes. |
| E2-C `UsbTransport` y `TransferController` | Conservar el contrato y las garantías: snapshot validado, chunks de hasta 16.384 bytes, parciales, cancelación, timeout por llamada, cierre en `finally` y resultado físico incierto tras intento fallido. Añadir pruebas sobre el adaptador; no debilitar el fake. |
| `AndroidUsbTransport` existente en `e2c1/physical` | Revisar y adaptar, no empezar suponiendo que falta. Exige descriptor/permiso, abre y reclama interfaz y usa `bulkTransfer`. Su endpoint `0x04`, interfaz 0/alt 0, clase 7/subclase 1/protocolo 2 y paquete 64 son expectativas a contrastar con la impresora real; rechazar coincidencias ambiguas. |
| Validación de PRN | Reutilizar longitud/hash y comparación del snapshot; no confiar en nombre de archivo o en una lectura incompleta. |
| `JobEngine`, `OneShot`, persistencia y recuperación | Reutilizar diseño de reserva antes del worker y no reintento, conservando incertidumbre; desacoplar selección de transporte y permiso real del `ProfiledFake`/`SimulatedPermission`. Revisar durabilidad, concurrencia y recuperación antes de operación física. No afirmar exactamente una vez por el gate host. |
| Informes y UI | Mantener diagnóstico fake intacto; variante física debe comunicar permiso real, bytes aceptados y resultado incierto sin llamar `SIMULACION_COMPLETADA` a una impresión ni prometer salida en papel. |

El build de E2-D1 excluye deliberadamente `e2c1/physical` y su auditoría rechaza símbolos USB: mantener ese aislamiento. La variante física requiere fuente, manifiesto, permisos y auditoría propios; no modificar accidentalmente el APK diagnóstico existente. El servidor LAN y Print Bridge permanecen fuera de esta etapa.

## Secuencia mínima hacia impresión

| Nivel | Objetivo y dependencias | Aceptación y evidencia mínima | Riesgo y autorización |
|---|---|---|---|
| 1. Detección e identificación | Enumerar USB Host y seleccionar Epson L120 VID:PID `04b8:005e`; depende de variante física auditada. | Descriptor completo y una única interfaz/endpoint compatibles con evidencia E2-B; registrar ausencia y ambigüedad. | Dispositivo equivocado o descriptor distinto: parar. Consulta física requiere autorización humana. |
| 2. Permiso USB real | Gestionar concesión y denegación del sistema para el dispositivo elegido. | Registrar solicitud, resultado y `hasPermission`; denegación no abre ni transmite. | Permiso puede caducar o dispositivo cambiar; autorización para interacción física/diálogo. |
| 3. Apertura y claim | Abrir dispositivo y reclamar interfaz sin transmitir; depende de 1–2. | Evidenciar open/claim y release/close, incluso ante fallos, sin datos OUT. | Claim puede fallar o afectar otra aplicación. Autorización diagnóstica explícita; 1–3 pueden agruparse en una sesión sin transferencia. |
| 4. Endpoint de salida | Identificar OUT bulk y contrastar dirección, tipo, interfaz y packet size con descriptor real. | Registrar descriptor y selección única; no asumir `0x04` por nombre de impresora. | Endpoint o interfaz equivocados; parar si ambiguo. Incluido en diagnóstico autorizado 1–3. |
| 5. Backend y pruebas host | Antes del hardware, adaptar `AndroidUsbTransport` en módulo separado; mocks de API Android y tests de selección, permiso, open/claim, parciales, timeout/error/desconexión, cleanup y ausencia de reintentos. | Suites host y revisión de código, contrato y artefacto; confirmar reserva y resultado incierto ante fallos. | Tests host no prueban plataforma ni impresora. Desarrollo local es reversible; no autoriza dispositivo. |
| 6. Transferencia controlada | Solo con 1–5 satisfactorios y mitigaciones de duplicado/recuperación; preparar PRN y reserva de un solo intento. | Registrar identidad/hash, permiso, bytes aceptados, retorno por escritura y limpieza; un fallo tras intento es resultado físico incierto y no se reintenta. | **Enviar bytes a endpoint OUT puede imprimir inmediatamente**, incluso antes de una señal de fin. No existe aquí una transferencia de PRN garantizada sin impresión; requiere autorización explícita para posible impresión física. |
| 7. Primera impresión física | La misma transferencia única de 6 puede ser la primera impresión; no enviar una segunda copia como etapa separada. | Además de evidencia USB, registrar observación humana del papel y resultado de impresora. `bulkTransfer` exitoso solo prueba aceptación de bytes, no impresión completa. | Riesgo de impresión parcial o duplicada; autorización independiente y plan de parada sin reintentos. |
| 8. Integración LAN | Solo tras validar backend físico, permisos, errores, reserva y primera operación. | Pruebas de autenticación, límites, estados inciertos y no duplicación extremo a extremo en entorno aislado. | No exponer impresión por red antes de resolver seguridad y recuperación; cualquier despliegue/uso físico requiere autorización propia. |

El orden práctico es **5 primero**, después diagnóstico conjunto 1–4, y finalmente una única operación autorizada que combine 6–7. El nivel 8 es posterior.

## Siguiente tarea recomendada

**Iniciar implementación local del backend USB físico en una variante separada**, reutilizando y auditando `AndroidUsbTransport`, con adaptadores de API Android sustituibles y pruebas host de fallos, parciales, permisos, limpieza e incertidumbre. Diseñar la integración con `JobEngine` sin tocar la reserva consumida ni el APK fake actual. Incluir en el diseño cómo resolver y verificar las brechas Android de duplicado y recuperación antes de permitir transferencia física. Esta recomendación no implementa ni ejecuta todavía el backend, no consulta Moto B y no autoriza acceso USB o impresión.
