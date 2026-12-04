# E2-D1 — lifecycle y recuperación con simulación

**Veredicto: NO-GO para dar E2-D1 por validada en Android.** GO limitado a compilación y pruebas host de la variante. La instrumentación y la muerte real de proceso no se han ejecutado en el Moto. Esta etapa no autoriza ni valida impresión física.

## Auditoría y decisión

Se revisaron E2C2C-REVISION-PREIMPRESION-20261201, PREP, R1, R2, E3-A/R4.1, E3-B y E4-SIM, así como sus fuentes pertinentes. PREP y R1 contienen backend físico; PREP retiene Activity en el worker, y R1 usa contexto de aplicación, pero su recuperación solo se ha modelado. R2 ya aísla el fake y reproduce la política de R1 con SharedPreferences. E4-SIM ensaya SQLite y commit antes de abrir fake, con buena cobertura host, pero no usa la misma política ni engine de R1. E3-A sigue NO-GO para bases históricas; E3-B y E4 no han demostrado su semántica Android real.

Se optó por **paquete independiente E2-D1 basado en R2**, con su propio UID/almacenamiento y solo fuentes comunes explícitas en build. Esto permite probar el lifecycle y reserva tipo R1; las garantías SQLite de E4 son evidencia complementaria, no garantías de E2-D1. No se migran ni leen datos de R1, R2, E3, E4 o Print Bridge. El permiso D1 es una variable en memoria **simulada**, denegada inicialmente, no es el permiso USB Android. Concederla no reserva ni inicia; el inicio requiere fichero íntegro, permiso simulado y confirmación aparte. Tras reiniciar vuelve a denegado. La concesión/denegación de Android USB real queda fuera del alcance de este paquete.

## Diseño y límites

`app/` contiene copia adaptada de UI/engine/profile de R2; build incluye únicamente Core y Fake de E2-C1 y OneShot/LifecyclePolicy/ReportExport de R1. Excluye todos los fuentes de transporte físico. Añade perfil de desconexión al cuarto write, perfiles preexistentes completo/parcial/error/fallo de persistencia y pausa de 30 s tras reserva para observar muerte antes de fake-open. La pausa termina y continúa automáticamente si no se mata el proceso; no es un bloqueo indefinido. Cancelar durante la pausa solicita cancelación, pero no interrumpe el sueño. No tratar la pausa como protección física.

La reserva `used` se confirma con `SharedPreferences.commit` antes de crear worker; la recuperación mapea estados confirmados o iniciados a incierto y no reinicia el fake. Cada reinstalación o limpieza de datos elimina la reserva; la propiedad es por almacenamiento de este paquete y no global. Un `commit` ambiguo, muerte abrupta, fallo de reporte y última llamada aún activa pueden impedir conocer exactamente los bytes. Checkpoints son límites inferiores, no transacciones con el fake. No hay Service ni garantía de supervivencia del proceso. El informe y sus escrituras son de mejor esfuerzo.

## Ejecución host y artefactos

Las suites R1 y R2 se ejecutaron con JDK y Kotlin de Nix, PRN E1-B verificado de 1.674.316 bytes; ambos exit 0. R1 cubrió gate y política lógica de lifecycle; R2 perfiles, cancelación y reserva. E2-D1 se ejecutó con:

```sh
TEST_DIR=${TMPDIR}/moto-e2d1-test-20261201 \
KOTLIN_HOME=${HERRAMIENTA_NIX} \
JAVA_HOME=${HERRAMIENTA_NIX} \
PRN_FILE=${TMPDIR}/e1b-prn-review.pmYEoS/e1b-1.prn bash experiments/e2d1/tools/test.sh
```

Exit 0: completo 103 llamadas/1.674.316 bytes, parcial 205/1.674.316, error y desconexión 4/49.152, cancelación, fallo de persistencia simulado, gate de un intento y cierre fake. El test de permiso verifica la variable, no el flujo integrado de Activity/Android. Los ensayos son JVM/fake: no verifican `SharedPreferences` Android, `Activity.recreate`, cancelación real del worker ni muerte real.

Build host final con `tools/build.sh` y `tools/build-instrumentation.sh`, SDK `${HOME}/Android/Sdk`, plataforma 36.1, minSdk 24, targetSdk 28; no existe prueba de ejecución API 24. Ambos APK en `/tmp`, firmados con la misma clave temporal de diagnóstico y verificados v2/v3:

| Artefacto | Package | SHA-256 |
|---|---|---|
| `${TMPDIR}/moto-e2d1-final-20261201/e2d1-debug.apk` | `org.motoprint.e2d1` | `5a012e140fcf5cf9ee569b56883c06ab11b6c4c11ce0c03d4308fe97a316bfaa` |
| `${TMPDIR}/moto-e2d1-instrument-final-20261201/e2d1-test.apk` | `org.motoprint.e2d1.test` | `cbb32ec8e0feb0a1598bf82d793b66c37cf19ee6fe61d6707f6712617b8e0555` |

Certificado de ambos SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`. La clave en `${TMPDIR}/moto-e2d1-final-20261201/test.keystore` y los APK son efímeros; un rebuild genera identidad nueva. No borrar ni reinstalar una app existente para resolver diferencias de firma sin decisión independiente.

`tools/audit-apk.py` sobre ambos terminó exit 0 sin símbolos USB Android/bulkTransfer/backend físico buscados ni bibliotecas `.so`; `aapt dump permissions` no enumeró permisos. Manifiesto de app: solo Activity lanzadora, sin USB host, backup ni red; test declara instrumentación dirigida al package diagnóstico. La allowlist de build y auditoría estática reducen el riesgo, pero no constituyen prueba formal de ausencia de toda vía dinámica. Builds generaron advertencias de JDK 25 y `javac --release 8`; no fallaron.

La instrumentación `LifecycleInstrumentation` prepara un ensayo de recreación antes de reserva: exige fakeRuns=0 y reserva=false; concede permiso simulado, recrea Activity, comprueba nueva instancia, permiso conservado en el mismo proceso, cero fakeRuns y reserva, y deniega permiso. Se compiló pero **no se ejecutó**; su monitor y aserciones pueden requerir corrección tras evidencia real. No prueba muerte de proceso, trabajo activo ni permisos USB.

## Protocolo Android pendiente — no ejecutado ni autorizado

1. Revisar fuentes, SHA y firmas de ambos APK, y que el package no exista con datos previos; preservar cualquier instalación existente. Obtener autorización específica para instalar y usar solo estos paquetes, sin impresora ni cambios a Print Bridge. Ejecutar instrumentación `org.motoprint.e2d1.test/org.motoprint.e2d1.test.LifecycleInstrumentation`, registrar resultado completo y exportar informe. Si el estado inicial no es virgen, el test debe fallar sin limpiarlo. Ejecutar también revisión manual de denegación: importar PRN, denegar, intentar revisión y confirmar que reserva=false, fakeRuns=0; conceder y comprobar que no inicia hasta confirmación independiente.
2. Verificar fixture por SHA `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e` y 1.674.316 bytes; importar con SAF. Perfil parcial lento, confirmar una vez y recrear Activity mientras está activo y después de terminar. Registrar estado, bytes, fakeRuns=1, comparación y cierre; intentar segunda confirmación debe bloquearse. Repetir escenarios completo, error, desconexión y cancelación en estados independientes, conservando evidencia de cada uno antes de cualquier limpieza explícitamente autorizada. Cada reset de datos destruye la reserva y no prueba recuperación.
3. En estado independiente, confirmar `PAUSA_TRAS_RESERVA`, observar CONFIRMADO, reserva=true y fakeRuns=0; enviar a background y terminar realmente el proceso sin borrar datos antes de que pasen 30 s. Comprobar con PID anterior y posterior que el proceso cambió; relanzar manualmente, verificar estado incierto, reserva=true, fakeRuns=0 y ningún reinicio automático. Si no se demuestra cambio de PID dentro de la ventana, resultado inconcluso. `am kill` puede no matar un proceso considerado activo; `force-stop` con autorización prueba terminación forzada, no equivale a muerte espontánea.
4. En otro estado independiente, elegir parcial lento y terminar el proceso después de observar TRANSFERENCIA_INICIADA y fakeRuns=1. Tras relanzar, confirmar proceso nuevo, resultado incierto, reserva=true, fakeRuns=1, sin nuevo worker ni reintento; último checkpoint es una cota anterior. Registrar observaciones incluso si no hay informe final.
5. Exportar informes antes de toda limpieza; registrar API/modelo, hashes, cada acción y tiempo, PID sin identificadores únicos, resultados y errores. El informe muestrea heap Java al inicio, durante callbacks y final: no es pico real, RSS ni memoria nativa; rotación o muerte pueden truncar las muestras. Si es posible complementar con mediciones de proceso autorizadas, registrar método y frecuencia sin llamarlas pico.

GO Android solo si todos los casos se observan y conservan, incluidos procesos realmente distintos y bloqueo de segundo intento; fallo, inconsistencia o evidencia ausente implica NO-GO/inconcluso. Un GO E2-D1 sería limitado a esta variante simulada y no demostraría permiso USB real, backend físico, durabilidad ante pérdida de energía ni impresión.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
