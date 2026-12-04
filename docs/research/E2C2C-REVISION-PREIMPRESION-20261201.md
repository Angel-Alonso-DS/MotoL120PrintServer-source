# Revisión previa a primera impresión física — 2026-12-01

**Veredicto: NO-GO para la primera impresión física con E2-C2C PREP.** GO limitado a las pruebas host y auditoría estática descritas aquí. No se ejecutó ADB, APK, USB físico ni impresión en esta revisión. Los resultados no validan color ni la aceptación del flujo por la L120.

## Antecedentes y alcance

Se revisaron E1-A, E1-B, E2-C1, E2-C2A y E2-C2C-PREP; también E2-C2C-R1/R2 y las auditorías E3-A, E3-B y E4-SIM. E1-A compiló Gutenprint para ARMv7/API 24; E1-B documenta generación en Moto G (4), API 24, con dos PRN iguales a la referencia host. Los análisis posteriores de E2, E3 y E4 no demuestran impresión física: usan simulación, modelos o auditorías estáticas.

E2-C2B, según información previamente proporcionada por el usuario y recogida en PREP, obtuvo permiso, apertura, claim, release y cierre con configuración 1, interfaz 0 y endpoint 04; también hubo una desconexión anterior. El informe original no se encontró en el repositorio y esta revisión no repitió la observación. Configuración y alterna activas no están demostradas. No se infiere que el flujo ESC/P2/EJL pueda imprimirse sin más negociación.

El repositorio estaba en `dev`, con numerosos archivos sin seguimiento preexistentes. No se realizaron operaciones Git de escritura ni se alteró Print Bridge.

## Identidad y patrón

La APK `experiments/e2c2c/artifacts/e2c2c-debug.apk`, package `org.motoprint.e2c2c`, tiene SHA-256 `00ab74a2be57de12a154bdde72c745d33daf014a55641a6c23da98e1af4e75ca`, coincidente con PREP. Es depurable y contiene transmisión física; no se instaló ni ejecutó. Un rebuild o cambio de firma obliga a identificar y auditar de nuevo el artefacto.

Se comprobó en esta revisión que `${TMPDIR}/e1b-prn-review.pmYEoS/e1b-1.prn` y `${TMPDIR}/e1b-evidence.GsYPaf/e1b-1.prn` miden 1.674.316 bytes y tienen SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`. Son temporales y pueden desaparecer. La entrada `docs/research/e0-evidencia/l120.pattern` tiene SHA-256 `3a7bf03a1573837d186eb89c45e03dc117e2a45b4e51327a97e2c2be4f434f0a`: contiene rampas y barridos de color y negro, pero no texto ni figuras geométricas explícitas; ocupa una zona nominal de aproximadamente un tercio de la página con desplazamiento 0,66. Sirve para explorar tintas y rampas, no para aceptar texto, escala o geometría. Los parámetros por defecto del driver no quedaron todos registrados. El parser de Gutenprint identifica raster multicolor, pero no es validación física independiente.

Antes de una prueba de aceptación integral se necesita un patrón de página documentado con bloques C/M/Y/K, texto y geometría; debe regenerarse y verificarse en host y Android. La APK PREP admite exclusivamente el hash E1-B: un nuevo patrón exige modificar la política, recompilar y volver a auditar, no alterar bytes del PRN existente.

## Evaluación de riesgos

| Tema | Resultado y límite |
|---|---|
| Activity/proceso | PREP retiene la Activity desde el worker; recreación y muerte real no se han probado. R1 cambia a engine con contexto de aplicación, pero sus pruebas de lifecycle siguen siendo modelos JVM; sin Service, no garantiza supervivencia. No sustituye automáticamente a PREP. |
| Reserva/no reintento | PREP usa `SharedPreferences.commit` antes de iniciar worker y persiste inicio antes del primer write; pruebas host de lógica pasan. Persistencia real API 24 y muerte en puntos críticos no están probadas. Borrar datos o reinstalar elimina la reserva. |
| Permiso y USB | Selector exige 04B8:005E, configuración única ID 1, interfaz 0 alterna 0 clase 7/1/2 y endpoint 04 bulk OUT/64; backend revalida y reclama sin force. El estado activo, permisos, callbacks y competencia reales no están verificados en esta APK. |
| Desconexión | Cancelación, parciales y cleanup se prueban con dobles; release/close son mejor esfuerzo y muerte abrupta puede omitirlos. Un fallo tras iniciar una llamada deja efecto físico incierto, incluso con retorno negativo. |
| Memoria | E1-B midió dos muestras de heap nativo, no pico. E2-C1.5 reportó por el usuario ~15,64 MiB Java muestreados en fake; no es pico ni medición física. E4-SIM mide host y conserva copias adicionales. Falta medición representativa en API 24. |
| Automatismo | La revisión de fuente y pruebas fake sitúan la escritura tras confirmación explícita y reserva; no demuestran el comportamiento de UI, preferencias y callbacks reales Android. No se reintenta automáticamente en las pruebas. |
| Reporte | Checkpoints son cotas anteriores al último commit, no bytes finales tras muerte; una escritura o exportación de informe puede fallar. Éxito bulk solo confirma aceptación por API, no página. |

E3-A R4.1 sigue NO-GO para bases históricas; E3-B y E4-SIM solo tienen GO acotado para considerar pruebas Android aisladas. No validan la variante física ni la reserva de E2-C2C.

## Comprobaciones de esta revisión

Se ejecutó `sha256sum experiments/e2c2c/artifacts/e2c2c-debug.apk` y `python3 experiments/e2c2c/tools/audit-apk.py experiments/e2c2c/artifacts/e2c2c-debug.apk`: hash anterior y auditoría exit 0; encontró símbolos físicos esperados, ninguno de los prohibidos auditados y ninguna `.so`. Una búsqueda estática no prueba todas las rutas dinámicas.

Con `JAVA_HOME=${HERRAMIENTA_NIX}` y `KOTLIN_HOME=${HERRAMIENTA_NIX}`:

```sh
TEST_DIR=${TMPDIR}/moto-e2c2c-oneshot-test-20261201 bash experiments/e2c2c/tools/test.sh
TEST_DIR=${TMPDIR}/moto-e2c2c-gate-test-20261201 PRN_FILE=${TMPDIR}/e1b-prn-review.pmYEoS/e1b-1.prn bash experiments/e2c2c/tools/test-integration.sh
```

Ambas terminaron exit 0: confirmación y reserva únicas, fallos/interrupción modelados, sin acción previa ni segundo intento; integración fake con parciales entregó 1.674.316 bytes exactos y release/close una vez. Resultados en `/tmp`, no en Android. El entorno contiene los dos valores de JAVA_HOME y KOTLIN_HOME indicados arriba; estos comandos requieren exportarlos previamente. La disponibilidad futura de rutas `/tmp` y `/nix/store` no está garantizada.

## Bloqueos y propuesta de validación

1. Diseñar y verificar un patrón adecuado; fijar tamaño, geometría, parámetros y hash. Adaptar la política de la variante elegida y auditar artefacto final.
2. Corregir o demostrar lifecycle, reserva y recuperación ante muerte con pruebas instrumentadas en API 24 usando una variante sin backend físico. Verificar importación, permiso denegado/concedido, ausencia de envío automático, recreación, cierre y reapertura; no borrar datos para eludir reservas. Un fake no prueba el backend real.
3. Medir memoria del patrón y presión razonable en Android; registrar máximo observado como muestra, no pico. Preparar manejo conservador de fallos de disco y reporte.
4. Cotejar evidencia USB y desconexión, configuración activa y alterna con diagnóstico sin transmisión; evaluar límites de lo que la API permite demostrar. Mantener Print Bridge como respaldo.
5. Revisar flujo ESC/P2 y riesgos de interrupción, backend, controles y firma/hash del APK definitivo. No agregar comandos de reinicio o mantenimiento por suposición. Si falta evidencia para alguno de los puntos, conservar NO-GO.

## Procedimiento físico propuesto, todavía no habilitado

Tras resolver bloqueos y revisar el artefacto final: comprobar hash y firma de APK, tamaño/hash del PRN y resumen del patrón; comprobar impresora, papel, tinta, batería, OTG y endpoint, preparar exportación del informe y acordar cómo liberar el dispositivo de Print Bridge sin desinstalarlo. Instalar y ejecutar solo cuando se haya autorizado esa acción; la revisión actual no la incluye. Revisar el resumen y confirmar una única página. Observar sin desconectar ni reintentar. Registrar versión, hashes, hora, descriptores, permiso, bytes/calls confirmados, error, release/close y observación humana separada de página, colores, texto y geometría. Ante fallo o interrupción desde el primer write, detener, conservar el informe y tratar el resultado como incierto; no reiniciar, reimprimir ni ejecutar mantenimiento automáticamente. Un resultado USB completo no confirma una página física. Decidir recuperación después de inspeccionar el estado.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
