# E2-D1-A-R6.1 — Corrección aislada del parser `ps`

## Captura y defecto

Se revisó `26-process-list.json` (evidencia o artefacto local no incluido) antes de editar: ADB exit 0, stderr vacío, salida terminada en salto de línea, cabecera `USER PID PPID VSIZE RSS WCHAN PC NAME` y 409 filas. Las 409 tienen nueve campos, con un estado adicional entre `PC` y `NAME`, pese a que la cabecera solo presenta ocho etiquetas. Estados registrados: `S` 401, `R` 5 y `D` 3. El parser de R4.3 exigía ocho campos y rechazaba la primera fila; R6 se detuvo sin instalar ni desinstalar.

## Cambio y semántica

En `tools/r4_live_preflight.py`, `parse_process_list` exige esa cabecera exacta por etiquetas y el formato de nueve campos `USER PID PPID VSIZE RSS WCHAN PC STATE NAME`. Admite separadores de espacios y tabulaciones. Exige al menos una fila y salto de línea final; rechaza filas vacías o con campos faltantes/adicionales, columnas distintas, PID cero o duplicado, campos numéricos inválidos, PC no hexadecimal, nombres, usuarios o WCHAN fuera de sus juegos explícitos y estados desconocidos. Los estados aceptados explícitamente son `R S D T t Z X x K W P I`; la captura ejercita `R S D`. Nombres admiten caracteres ASCII alfanuméricos y `_ . / : @ + -`; formatos distintos se rechazan para revisión, incluso si otra versión de Android pudiera producirlos legítimamente.

El resumen conserva, para coincidencias, nombre, usuario, PID, PPID, estado y clasificación: package principal, package test o posibles secundarios con prefijo de package y `:` o `.`. El resultado es una instantánea informativa, no un dictamen de actividad. La captura cruda se conserva por el adaptador tal como antes; no se modificó evidencia histórica. El rechazo incluye salida truncada sin salto final y filas truncadas o malformadas, pero `ps` no proporciona marcador final: una captura truncada exactamente tras una fila completa o un nombre que se haya truncado y aún parezca válido puede pasar. Tampoco se descubren procesos con nombres independientes del package.

## Pruebas y reanálisis

`tools/test_r4_live_preflight.py` ahora usa filas con estado y añade una prueba con el contenido completo conservado de R6. Otras pruebas alteran la cabecera, omiten o añaden campos, corrompen PID, PC, estado o nombre, eliminan salto final o agregan líneas vacías; también ejercitan estados `S/R/D`, separadores, procesos exactos y secundarios, duplicados y parada del coordinador ante errores. Las respuestas simuladas existentes se actualizaron al formato observado.

`python3 -B -m unittest discover -s experiments/e2d1/tools -p 'test_*.py' -v`: **45 pruebas host, OK**. No se ejecutó ADB.

El parser actualizado analizó las **409 filas** de la captura guardada y devolvió `related_processes: []`: no se identificaron procesos cuyos nombres fueran exactamente los packages de app o test, ni nombres derivados por los prefijos admitidos. Es una observación histórica limitada a ese instante y a esos nombres; no demuestra `running=false`, `importing=false`, ausencia de workers transitorios ni ausencia actual de actividad.

## Veredicto

**GO para la corrección local del parser y su evaluación posterior** con formatos compatibles; ante cualquier formato distinto debe detenerse y revisarse. **NO-GO para inferir inactividad o ejecutar reinstalación con esta captura histórica.** No se consultó Moto B, no se modificaron aplicaciones ni evidencias anteriores y no se hicieron operaciones Git de escritura. La reinstalación no está autorizada por esta tarea.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
