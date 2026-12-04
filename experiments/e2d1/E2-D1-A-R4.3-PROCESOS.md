# E2-D1-A-R4.3 — Observabilidad de procesos

## Defecto y corrección

El adaptador `tools/run_r4_readonly.py` conservaba únicamente la cabecera de `ps` y filas cuyo último campo era exactamente uno de los dos packages. El validador de `tools/r4_live_preflight.py` solo exigía texto no vacío: una cabecera satisfacía el paso, incluso con datos filtrados o incompletos. El PASS no demostraba ausencia de procesos ni de trabajo.

Ahora se guarda en `16-process-list.json` la salida completa original recibida por el ejecutor, sin filtrar, junto con argv, hora UTC, exit y stderr. Para `ps`, UTF-8 con `surrogateescape` y escapes JSON preserva también bytes no UTF-8 al reconstruirlos con el mismo mecanismo. Se guarda primero la captura; si el parseo local falla, se conserva esa evidencia y se detiene el coordinador. Si se analiza correctamente, `process_summary` se agrega al mismo JSON sin sustituir `stdout`. La captura contiene también nombres de procesos ajenos: debe tratarse como evidencia del sistema y compartirse con el cuidado correspondiente.

## Semántica del validador

`parse_process_list` acepta exclusivamente la cabecera Android 7 observada `USER PID PPID VSIZE RSS WCHAN PC NAME`, con espacios o tabulaciones entre campos, al menos una fila completa y salto de línea final. Cada fila debe tener ocho campos, PID positivo único, PPID/VSIZE/RSS numéricos y PC hexadecimal. Rechaza salida vacía, cabecera sola, columnas desconocidas o ambiguas, fila incompleta, valores malformados y PID duplicado. ADB no cero, stderr inesperado o excepción local detienen la secuencia antes del siguiente paso. Un formato válido sin coincidencias se acepta **solo como instantánea informativa**, no certifica inactividad.

El resumen incluye cantidad total de filas y, para cada coincidencia, usuario, PID, PPID y nombre: package principal exacto `main`; package de test exacto `instrumentation_package`; nombres que comienzan con cada package más `:` o `.` como posibles secundarios, dando prioridad al package test. Son clasificaciones por nombre, no prueba de propiedad, actividad o ejecución de instrumentación. Un nombre diferente, truncado o independiente puede no asociarse; la instrumentación puede ejecutarse en el proceso objetivo. Se preservan todas las filas originales para revisión humana. Una truncación que termine justo tras una fila completa no puede detectarse con este formato `ps` sin marcador de fin verificable: exit 0 y salto final no demuestran completitud absoluta.

El PASS del paso significa únicamente que el comando y la tabla recibida cumplieron esas comprobaciones. No exige ni afirma valores de `JobEngine.running` o `JobEngine.importing`, ni que no existan workers. La presencia de proceso tampoco demuestra trabajo activo. Un resultado ambiguo o formato distinto requiere detener y revisar, no adaptar automáticamente la interpretación.

## Pruebas host

Las pruebas ejercitan cabecera real archivada de R4.2 (rechazada por carecer de filas) y filas de ejemplo construidas con el formato observado y el PID <ID_LOCAL> descrito en R2/R3; no se dispone de una captura histórica completa de `ps` con proceso principal para usar como fixture real. Cubren proceso principal, package test, secundarios, múltiples procesos, ningún objetivo con otras filas, espacios/tabuladores, cabecera sola, fila incompleta/sin salto, columnas inesperadas, PID duplicado, error ADB y excepción local del parser. Verifican parada sin paso posterior y que la captura original permanece intacta tanto con resumen como con excepción. Los tests existentes prueban errores simulados en los 31 pasos.

Se ejecuta la suite `python3 -B -m unittest discover -s experiments/e2d1/tools -p 'test_*.py' -v` solo en el host; véase resultado al final de esta sección. Las pruebas no conectan con Moto B y no prueban todas las variantes de salida de Android.

Resultado: **43 pruebas, OK**.

## Evidencia anterior y límites

Se revisaron las 31 evidencias de `e2d1a-r42-20261201-202846` y la auditoría R4.2: 01–15 y 17–31 siguen siendo útiles como observaciones históricas de identidad, APK, usuarios, inventario, informe y auditoría estática, con los límites de dicha auditoría. No prueban el estado actual. Los hashes instalados 08/11 conservaron ambos códigos de tubería y coincidieron con los esperados. Ningún resultado histórico permite omitir su repetición al evaluar un preflight futuro.

El paso 16 R4.2 conservó solo la cabecera filtrada: es útil para identificar el formato de columnas, pero no permite reconstruir las filas originales ni comparar procesos. Necesita una captura nueva y completa. R3 documenta que R2 y R3 observaron el proceso principal PID <ID_LOCAL> en espera; es evidencia histórica de presencia, no de actividad de workers. En una futura comparación, revisar nombre, usuario, PID/PPID, cantidad y posibles secundarios frente a esas observaciones, y registrar diferencias sin deducir continuidad por igualdad o diferencia de PID: pueden terminar, reiniciarse y reutilizarse. Un proceso presente no invalida automáticamente el criterio contextual de R3; cualquier evidencia positiva de trabajo o cambio inexplicado exige parar y revisar.

El usuario declaró no haber abierto la aplicación ni importado PRN o iniciado simulaciones desde la instrumentación fallida; es declaración contextual, no lectura técnica del teléfono. Preferencias y archivos observados, código y registro best effort son indicios complementarios. Un worker transitorio puede empezar y terminar entre capturas, incluso antes de un temporal o sin log; las lecturas no son atómicas y pueden existir carreras. Usuario invitado 10 privado permanece sin inspeccionar. Los indicadores volátiles siguen sin lectura directa; no se exige demostrar valores de RAM ni se declara el engine inactivo. Persisten posibles efectos de PackageManager en el proceso principal y falta de prueba previa de actualización exitosa en Moto B.

## Procedimiento futuro y condiciones de parada

Solo en una fase posterior con autorización de lectura vigente, usar un directorio nuevo de evidencia y ejecutar el preflight completo de solo lectura. Revisar los 31 registros, incluida la salida íntegra de `ps`, su resumen, códigos y stderr, así como identidad, usuarios, ambos estados de cada hash, firmas, inventarios e informe. Comparar el proceso observado con R2/R3 y el contexto declarado, reconfirmar control del dispositivo y evaluar específicamente cualquier proceso secundario o actividad conocida. Revisar la salida original incluso con resumen vacío; ninguna instantánea de `ps` es una garantía de ausencia de trabajo.

Detener ante error local o ADB, desconexión, salida de `ps` incompleta o inesperada, identidad/hash/firma o usuarios inconsistentes, inventarios ambiguos, PRN o temporales nuevos, reserva o eventos de importación/simulación, actividad concurrente conocida o imposibilidad de comparar. Revisar los límites restantes y los cambios imprevistos antes de considerar una decisión posterior. Una captura de `ps` aparentemente completa no elimina las carreras ni acredita el estado del usuario adicional. La actualización de R1 y cualquier ejecución de instrumentación requieren decisiones y autorizaciones separadas; este procedimiento no las concede.

## Veredicto

**GO para repetir posteriormente el preflight de solo lectura**, sujeto a autorización de lectura vigente y a detenerse ante las condiciones anteriores. Es GO de preparación local, no un resultado de dispositivo ni autorización para actualizar R1. No se ejecutó el nuevo preflight ni ADB en esta tarea; no se modificaron JobEngine, MainActivity ni las APK.
