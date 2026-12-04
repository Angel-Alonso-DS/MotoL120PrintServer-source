# E2-P1 — Implementación local del backend USB físico

## Componentes y arquitectura

La variante local independiente `org.motoprint.e2p1.physical` reutiliza `UsbTransport`, `TransferController`, `OneShot` y `recoverState` sin modificar sus fuentes. La lógica de apertura, claim, `bulkTransfer`, release y close se adaptó del `AndroidUsbTransport` existente; se tomaron de E2-B los criterios de selección y el enfoque de diagnóstico sin envío. No se ha cambiado el APK o el build E2-D1, que sigue excluyendo backend físico.

- `src/org/motoprint/e2p1/PhysicalUsb.kt`: puertos sustituibles, selección única por descriptor, permiso separado, apertura, claim `force=false`, escritura, comprobación de conexión/permiso y limpieza. Rechaza dispositivos, interfaces o endpoints ambiguos; las constantes Epson son expectativas de código, pendientes de cotejo en hardware. `OpenOnlyDiagnostic.inspect` no invoca `bulkOut`.
- `src/org/motoprint/e2p1/PhysicalJob.kt`: verifica identidad esperada del PRN, usa `OneShot` para reservar antes del controlador y registra intento antes de escribir. Distingue no iniciado, intento iniciado, bytes aceptados sin confirmación en papel y resultado físico incierto. Existe una categoría reservada para futura observación humana, pero este módulo nunca la asigna. No hay reintento automático.
- `android/src/org/motoprint/e2p1/AndroidPorts.kt`: adaptador `UsbManager`/`UsbDeviceConnection`, solicitud de permiso explícita mediante `PendingIntent` suministrado y reserva `SharedPreferences.commit`; recuperación explícita sin iniciar trabajo. La serialización de reservas es solo dentro de un proceso.
- `android/AndroidManifest.xml`: identidad propia y USB Host, sin Activity, receiver, servicio, filtro de conexión, red ni arranque automático. Es una base local sin pantalla ni ejecutable desplegable preparado; la gestión completa de UI/receiver de permiso y su seguridad quedan pendientes.
- `tests/PhysicalTests.kt` y `tools/test.sh`: pruebas host y compilación del adaptador contra stubs del SDK. No se creó ni instaló APK.

## Pruebas host

La suite E2-P1 terminó exit 0: **37 pruebas**. Cubre dispositivo correcto/ausente/incorrecto/ambiguo, identidad de interfaz duplicada, descriptores y endpoints incorrectos, permiso denegado/perdido, apertura y claim, envío completo/parcial, retornos negativos/cero/inválidos, desconexión, cancelación, fallos de release/close, diagnóstico sin bytes, reserva fallida, duplicados secuenciales y concurrentes con store fake, persistencia fallida y resultado incierto sin reintentos. También compila el adaptador Android contra `android-36.1/android.jar`, sin ejecutarlo en Android.

Pasó la regresión host existente `experiments/e2c1/tools/test.sh`. La regresión `IntegrityRegression.kt` pasó sus siete comprobaciones: snapshot, límites, hash/truncamiento, mutación de fuente/buffer, fallo parcial e incertidumbre. Las dos primeras compilaciones E2-P1 detectaron errores locales de tipos que se corrigieron; la ejecución final pasó sin advertencias. No se ejecutaron pruebas históricas ajenas a estas dependencias.

## Garantías y límites

En el modelo host, el controlador valida snapshot y hash antes de abrir, limita escrituras a 16.384 bytes, contabiliza lo aceptado y cierra recursos; el job exige reserva sincrónica antes de ejecución y nunca vuelve a intentar por sí mismo. Un fallo después de intentar una escritura se trata conservadoramente como resultado físico incierto. El éxito de USB se denomina `USB_ACCEPTED_NOT_PAPER_CONFIRMED`: no demuestra impresión completa ni calidad del papel.

La durabilidad real de `SharedPreferences.commit`, muerte del proceso, carreras entre procesos, reinicios y pérdida de energía **no están demostradas**. Una reserva con commit fallido o ambiguo bloquea en el proceso actual, pero no garantiza bloqueo tras reinicio si el almacenamiento no persistió. La recuperación recibe del integrador el estado del worker: falta coordinar esa información de forma fiable con el lifecycle y evitar carreras. No se afirma exactly-once. El runner y adaptadores son APIs locales: todavía debe construirse una integración que impida cualquier ruta de transferencia que eluda la reserva, y probarse en Android. No existe implementación de observación humana del papel ni permiso USB real validado.

Quedan pendientes un diagnóstico Android con identidad independiente, receiver de permiso de alcance seguro y manejo de concesión/denegación/cambio de dispositivo; pruebas Android de concurrencia, rechazo efectivo de duplicados, muerte tras reserva y tras inicio, recuperación sin reintento y limpieza; y verificación real del descriptor, interfaz y endpoint sin enviar datos. Un timeout de `bulkTransfer` negativo no distingue por sí solo todas las causas; una desconexión o fallo tras intento puede haber enviado bytes. No hay timeout global que pruebe que una llamada nativa haya terminado. La UI/servidor LAN no están implementados.

## Veredicto

**GO condicionado para preparar una variante diagnóstica física sin transferencia**, tras revisar e integrar una interfaz de diagnóstico que solo seleccione, solicite permiso, abra/reclame y libere/cierre; su uso sobre Moto B o la Epson requiere autorización independiente. **NO-GO para enviar datos o imprimir** hasta cerrar las brechas Android de permiso, reserva/duplicados y recuperación, revisar el acoplamiento que impida eludir la reserva y validar descriptor y limpieza en hardware. Cualquier futura transferencia OUT puede producir impresión y requiere autorización explícita propia.

No se ejecutó ADB, no se accedió a hardware ni se enviaron datos a la impresora. Se conservó la reserva y los APK existentes; no se realizaron operaciones Git de escritura.
