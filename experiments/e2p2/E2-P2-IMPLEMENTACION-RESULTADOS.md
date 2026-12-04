# E2-P2 — Diagnóstico USB físico sin transferencia

## Resultado y arquitectura

Aplicación independiente `org.motoprint.e2p2`, implementada en Java para API mínima 24. Una Activity presenta tres acciones manuales: enumeración, solicitud del permiso USB del sistema y diagnóstico open/claim/release/close. El encabezado indica «DIAGNÓSTICO USB — SIN TRANSFERENCIA NI IMPRESIÓN». Los eventos se muestran como pares `clave=valor`, seleccionables para documentar el resultado. El registro vive en memoria y se pierde al destruir la Activity; no es una traza durable.

Se reutilizan los criterios de E2-P1, no su clase de transporte: `Diagnostic.Session` solo ofrece `claim`, `release` y `close`, y el APK no incorpora `PhysicalUsbTransport` ni `bulkOut`. El selector exige un único dispositivo VID/PID `04b8:005e`, clase 0 o 7, interfaz única 0/alterna 0/clase 7/subclase 1/protocolo 2 y endpoint único bulk OUT 0x04/paquete 64. Son **expectativas históricas**, no descriptores verificados en esta etapa. Se muestran todas las interfaces, alternas y endpoints enumerados, incluso si la selección falla.

El permiso se solicita solo por botón con `PendingIntent` dirigido al paquete. El receiver dinámico correlaciona la solicitud pendiente, comprueba conexión y `hasPermission`; una respuesta nunca abre la conexión. En API 33+ se registra como no exportado; en API 24–32 el broadcast dinámico no aporta autenticación fuerte del emisor, por lo que no se considera una prueba de origen: solo se informa concesión si el sistema confirma permiso y dispositivo. Una notificación falsa puede afectar la disponibilidad del resultado; no puede iniciar apertura. El dispositivo y permiso se vuelven a comprobar antes de abrir/reclamar. La apertura se hace solo al pulsar Diagnosticar, el claim usa `force=false`, y un guard atómico impide sesiones simultáneas en la instancia. El cierre se intenta tras toda apertura; release solo tras claim exitoso. Fallos de limpieza terminan en `LIMPIEZA_INCIERTA`.

El diagnóstico corre en el hilo de interfaz: una llamada USB bloqueada puede congelar temporalmente la pantalla; no hay timeout global ni se acredita que el kernel haya completado una operación. No se abre automáticamente al conectar, ni se implementan importación PRN, comandos, red o impresión.

## Archivos y pruebas

- Nuevos: `app/AndroidManifest.xml`, `app/src/org/motoprint/e2p2/{Diagnostic,MainActivity}.java`, `tests/DiagnosticTests.java`, `tools/{test.sh,build.sh,audit-apk.py}`, este informe y el APK local ignorado en `artifacts/`.
- Referencias consolidadas actualizadas: `docs/ESTADO.md`, `docs/RESULTADOS.md` y `docs/CONTINUIDAD.md`. No se modificaron E2-P1, E2-D1 ni sus evidencias.
- Suite host Java: **23 comprobaciones PASS**, exit 0. Cubre selección correcta, ausencia, ambigüedad de dispositivo/interfaz/endpoint, descriptor incompatible, permiso denegado/concedido/perdido, apertura y claim fallidos, desconexión antes y después del claim, excepciones, release/close, sesión concurrente y contrato sin escritura. La comprobación del contrato no sustituye la auditoría Android.
- Compilación con SDK `android-36.1`, build-tools 36.0.0 y D8 37.0.0, JDK 25, Java 8 y minSdk 24. Compilación y pruebas muestran avisos de opciones Java 8 obsoletas; compilación informa además API deprecadas y `apksigner` avisa sobre acceso nativo de JDK. Son advertencias, no pruebas Android. Tras construir el APK se ampliaron únicamente los tests y el script de auditoría; no cambiaron sus fuentes de aplicación ni manifiesto.

## APK y auditoría

- APK: `experiments/e2p2/artifacts/e2p2-diagnostic.apk` (archivo generado, excluido por `.gitignore`); tamaño **29.075 bytes**, SHA-256 `9fd7b1a3ec0d80aaadbc1c875e8e06a07cd0b580af876f12655b02cce28b9d92`.
- Package `org.motoprint.e2p2`; versionCode **1**, versionName **0.1**, minSdk **24**, targetSdk **28**.
- Certificado local de prueba `CN=E2P2 local diagnostic`, SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`; firmas v2/v3 verificadas. No es firma de distribución; la clave temporal quedó fuera del repositorio.
- Manifiesto: USB Host opcional, sin `uses-permission`, sin servicio ni receiver declarado; una sola Activity lanzadora exportada. `allowBackup=false`, `debuggable=true`. El receiver de permiso/desconexión es dinámico, registrado mientras la Activity está visible.
- Archivo: un `classes.dex`, sin bibliotecas nativas. La auditoría de símbolos no detectó `bulkTransfer`, `controlTransfer`, `UsbRequest`, `requestWait`, `openAccessory`, apertura de documento ni socket; detectó los símbolos esperados de enumeración, permiso y conexión. `dexdump` confirmó las invocaciones de enumeración, descriptores, permiso, open, claim con `false`, release y close, sin llamadas de transferencia prohibidas.
- Revisión de rutas: el único punto de entrada declarado es la Activity; su receiver registra estado y nunca abre. Los botones son las únicas rutas hacia solicitud o sesión; el código compilado usa únicamente clases Java propias y API Android, sin biblioteca de transporte ni código nativo. La búsqueda de símbolos y revisión estática no prueban exhaustivamente el comportamiento de runtime o del sistema USB.

No se instaló ni ejecutó el APK en Android; no se usó ADB ni se accedió a hardware. Permiso real, funcionamiento del receiver, descriptores, claim y limpieza física siguen sin validarse. La app no demuestra ni intenta transferencia, impresión o garantías de reserva. La reserva E2-D1 permanece consumida y no debe restablecerse.

## Procedimiento futuro, todavía no autorizado

**Antes de instalar o conectar:** solicitar autorización independiente para instalación y diagnóstico físico sin transferencia; verificar hash del APK y package, preparar OTG y preservar la reserva y otras aplicaciones. El APK es independiente y depurable; revisar el riesgo de instalarlo en el dispositivo elegido.

1. Tras autorización, instalar manualmente el APK independiente por el medio aprobado; no reinstalar ni modificar otras aplicaciones.
2. Conectar la Epson mediante OTG y abrir E2-P2. Pulsar **Enumerar e identificar** y registrar VID/PID, todas las interfaces/alternas/endpoints y selección. Las expectativas pueden no corresponder al hardware; no forzar nada.
3. Solo si existe una selección inequívoca, pulsar **Solicitar permiso USB** y concederlo en el diálogo Android únicamente para el dispositivo esperado. Registrar concesión/denegación y comprobación posterior; el diálogo no inicia diagnóstico.
4. Solo con permiso confirmado y tras la autorización pertinente, pulsar una vez **Diagnosticar apertura y cierre**. Registrar `open`, `claim`, `release`, `close` y estado final. No repetir automáticamente.
5. Conservar una captura o transcripción del resultado y anotar versión, hash del APK, fecha, descriptores y cualquier anomalía, revisando datos privados antes de compartir. La pantalla es seleccionable; el registro es volátil.

**Detenerse** ante dispositivo ausente o ambiguo, descriptor distinto, denegación o pérdida de permiso, desconexión, apertura/claim fallidos, excepción, bloqueo o limpieza incierta. No forzar claim ni transmitir bytes. Una transferencia futura requiere evaluación, integración de reserva y autorización explícitas distintas.

## Veredicto

**GO condicionado para solicitar autorización independiente de instalación y diagnóstico físico sin transferencia**, sujeto a revisión humana del APK, manifiesto, evidencia host y procedimiento; no es autorización para ejecutarlo. **NO-GO para transferencia o impresión**: no se han validado permiso y limpieza físicos ni las garantías Android de reserva, duplicados y recuperación. La evidencia disponible no constituye prueba de seguridad de runtime.
