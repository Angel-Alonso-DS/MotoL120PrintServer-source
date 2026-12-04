# E2-D1-A-R3 — investigación del preflight bloqueado

**GO condicionado para considerar una nueva autorización de actualización exclusiva del APK de test, usando el criterio alternativo de abajo.** No es GO para actualizar ahora ni una demostración directa de `running=false` e `importing=false`. La autorización y las condiciones de R2 no se cambiaron: aquella actualización sigue sin ejecutarse.

## Causa del bloqueo

E2-D1-A-R2 exigía confirmar sin ambigüedad que no existía trabajo activo antes de actualizar. Se observó un proceso principal vivo, pero no había una lectura disponible de los campos volátiles del engine ni una Activity visible que los mostrara. Por la condición de parada se detuvo la actualización. Un proceso vivo no equivale a worker activo; tampoco su estado de espera en `ps` demuestra que todos sus hilos estén inactivos.

## Rutas y estado del engine

En [JobEngine.kt](app/src/org/motoprint/e2d1/JobEngine.kt), `running`, `importing` y el token existen en memoria del singleton del proceso. La Activity y su Handler refrescan el estado y registran eventos; crear o recrear Activity no lanza por sí mismo un worker. [LifecyclePolicy.kt](../e2c2c-r1/app/src/org/motoprint/e2c2cr1/LifecyclePolicy.kt) convierte estados persistentes de confirmación o transferencia interrumpida a incierto al recuperar; no reanuda trabajo.

Las rutas de worker identificadas son:

1. **Importación:** la UI abre el selector y `onActivityResult` llama a `importFile`; este marca `importing=true` y crea un hilo antes de copiar a `import-*.tmp`, validar y renombrar a `e1b.prn`. No exige reserva. Por ello puede existir brevemente un worker de importación con reserva ausente y antes de que se vea el temporal; el registro es de mejor esfuerzo y puede fallar. La ausencia de PRN, temporal y log no demuestra por sí sola `importing=false`.
2. **Simulación:** la UI requiere permiso simulado, archivo, revisión y confirmación positiva. `confirmAndStart` comprueba ocupado/reserva/archivo/permiso y confirma la reserva antes de crear el hilo. Bajo ejecución normal, sin concurrencia o fallos de persistencia, un hilo de simulación no debería arrancar sin que la reserva se haya confirmado. Una observación posterior de archivo ausente no es prueba absoluta de lo ocurrido en memoria; la escritura fallida, el caché de preferencias y las carreras deben tratarse como límites. El fake no abre automáticamente al recrear.

La instrumentación original, según su fuente, solo inició Activity, concedió permiso simulado y solicitó recreación; no pulsó importar ni confirmar. Tras su fallo podían quedar en memoria el singleton, permiso simulado concedido, Activity/Handler o proceso sin Activity. Por el flujo de esa prueba no se espera un worker de importación o simulación. Eso depende también de que no haya habido interacción posterior; la salida de la instrumentación no registra cada paso como evento independiente. No se puede leer directamente el booleano volátil mediante los mecanismos de solo lectura usados.

## Evidencia actual, ausencia y desconocido

Consultas realizadas en esta investigación, todas de lectura y sin iniciar app:

- `adb devices -l`: un Moto G (4) autorizado en `${SERIAL_ADB}`. `adb shell pm list users`: usuario 0 activo y usuario adicional invitado. El primer intento de enumerar desde sandbox falló por `Operation not permitted` al abrir el listener ADB; se repitió con acceso autorizado.
- `adb -s ${SERIAL_ADB} shell run-as org.motoprint.e2d1 ls -la shared_prefs`: directorio vacío para usuario 0; `ls -la files`: solo `informe.txt`, 501 bytes, sin PRN ni temporal visibles. Su `cat` conserva `SIN_ARCHIVO`, `fakeRuns=0`, concesión simulada y `onCreate; recreada=true`, sin registro de importación o fake.
- `adb -s ${SERIAL_ADB} shell ps | rg 'org\.motoprint\.e2d1(\.test)?$'`: un proceso `org.motoprint.e2d1`, usuario 0, PID <ID_LOCAL>, en espera. Es el mismo PID registrado en R2, pero puede estar vivo sin ejecutar trabajo; no es medición de los campos del engine.

**Evidencia de trabajo activo:** ninguna observada en esas consultas. **Evidencia a favor de ausencia:** fuente y pasos conocidos de la instrumentación, ausencia de PRN/preferencias/temporales visibles e informe sin trabajo. **Desconocido:** los campos y todos los hilos en tiempo real, una importación transitoria o intervención concurrente, integridad/actualidad completa del log best effort y la situación privada del usuario adicional. Estas consultas no constituyen una instantánea atómica; no prueban ausencia matemática de trabajo.

El usuario adicional figura como invitado no activo en la salida consultada. `dumpsys` anterior indica ambos packages instalados para usuarios 0 y 10 y `ceDataInode=0` para el invitado, lo que no prueba ausencia de datos privados ni de trabajo histórico. `run-as` de esta sesión inspecciona usuario 0; no cambiar de usuario, elevar privilegios o acceder a almacenamiento privado ajeno para cerrar esa brecha. El APK es código de paquete compartido entre usuarios y una actualización puede afectar la versión disponible a ambos; conservar la lista de usuarios y evaluar el efecto sin afirmar que sus datos fueron inspeccionados.

## Riesgo de actualización del test frente a ejecución

`org.motoprint.e2d1.test` y `org.motoprint.e2d1` son packages/UID distintos en la evidencia R2; actualizar el primero pretende cambiar su APK, no escribir las preferencias del segundo. Igualdad de firma, `install -r` y esa separación no garantizan que Android no mate o reinicie procesos ni que el firmware no tenga efectos laterales. No se ha probado en Moto B la actualización del test mientras el target tiene proceso vivo. Si hubiese importación o simulación, una terminación podría interrumpirla y dejar resultado incompleto o incierto; la actualización no debe suponerse inocua solo por afectar otro package. Tras cualquier futura operación habría que verificar APK, UID, datos y logs, sin prometer estabilidad del proceso.

Ejecutar después la instrumentación es una operación distinta: Android la ejecuta contra el package objetivo y sus componentes, y el test R1 abre y recrea la Activity, cambia el permiso simulado y escribe logs de la app. Eso puede alterar estado de proceso aunque no inicie el fake; no se debe confundir con instalar el APK. [Android: elemento instrumentation](https://developer.android.com/guide/topics/manifest/instrumentation-element). Ningún riesgo evaluado aquí implica acceso a impresora, ni autoriza impresión.

## Criterio original y alternativa propuesta

| Criterio | Ventaja | Límite |
|---|---|---|
| R2: verificar sin ambigüedad ausencia de trabajo en RAM | Bloquea ante toda incertidumbre | No existe lectura pública de `running`/`importing` en este diseño sin iniciar o instrumentar la app; proceso vivo por sí solo deja el criterio incumplido. |
| Alternativo contextual: considerar ausencia **razonablemente sustentada**, sin exigir lectura RAM | Permite una decisión proporcional para este test aislado | No garantiza ausencia de worker, efectos de package manager ni estado del usuario adicional; exige aceptación explícita de riesgo y conserva paradas estrictas. |

Para **considerar** autorización del criterio alternativo, repetir inmediatamente antes de una eventual actualización: identidad/hash/firma y package de ambos APK; API/build/ADB/usuarios; inventario usuario 0 y sus hashes, preferencias y registro; evidencia de que la instrumentación anterior solo ejecutó permiso y recreación; ausencia de PRN y temporales, reserva/fakeRuns persistentes por defecto y sin eventos de importación, confirmación o fake. Confirmar con el usuario que no hubo interacción o trabajo adicional desde la última evidencia y que se mantiene control del dispositivo durante la operación. Registrar la incertidumbre sobre RAM y usuario adicional; `ps` o una app sin ventana no convierten esto en una prueba directa. No abrir la app para inspeccionar: su inicialización puede escribir log y recuperación.

Condiciones de parada: cualquier identidad/firma distinta, cambio de usuarios o de archivos relevantes, PRN o temporal nuevo, reserva consumida, log nuevo de importación/confirmación/fake, actividad concurrente conocida, falta de acceso read-only, desconexión, estado imposible de comparar o expectativa de trabajo en usuario adicional. Si la futura actualización se autoriza, solo un intento dirigido al test, registro y comparación posterior de ambos APK, UID, datos e informe; detenerse ante resultado o cambios ambiguos. Ninguna condición aquí modifica automáticamente las instrucciones previas, autoriza ese intento o sustituye autorización separada para ejecutar R1.

## Veredicto y límites

El requisito de demostrar directamente ambos booleanos es más fuerte de lo que permiten las lecturas actuales y no es indispensable como **garantía absoluta** si se decide aceptar la incertidumbre para una actualización de test aislado. La ausencia razonable se apoya en varias evidencias independientes, no en el PID ni solo en la falta de archivos. El riesgo residual de concurrencia y terminación por el sistema permanece; no existe prueba directa de seguridad absoluta. Por ello se recomienda GO solo para **considerar una nueva autorización** con las condiciones anteriores; NO-GO para afirmar engine definitivamente inactivo o actualizar automáticamente.

No se instaló, actualizó, inició ni detuvo app; no se ejecutó instrumentación, simulación, USB físico, impresión, borrado de datos, Git de escritura o cambios a Print Bridge. No se accedió a datos privados de usuario adicional.
