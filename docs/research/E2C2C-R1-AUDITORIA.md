# E2-C2C-R1 — Ciclo de vida, observabilidad y gate

**Veredicto: GO limitado para compilación y lógica JVM simulada; NO-GO para instalación, ejecución física e impresión.** R1 contiene `bulkTransfer` y requiere revisión humana y autorización posterior. No se instaló ni ejecutó la APK; no se usó ADB contra Moto G4, USB físico ni la impresora. No se ejecutaron pruebas Android instrumentadas.

## Artefactos y diferencias exactas

- Nueva APK R1 (evidencia o artefacto local no incluido), package `org.motoprint.e2c2cr1`, versión `0.2-e2c2c-r1`, SHA-256 `32466dcb102f9c8cbb6caef99b69483f6ff714b9c0361ebe6bcf23fa990e7133`. Firma local v2/v3 verificada, clave temporal por build, depurable, backup deshabilitado, minSdk 24 y targetSdk 28.
- APK PREP histórica (evidencia o artefacto local no incluido), package `org.motoprint.e2c2c`, SHA-256 `00ab74a2be57de12a154bdde72c745d33daf014a55641a6c23da98e1af4e75ca`, conservada sin cambios; **tampoco está autorizada para uso físico**.
- R1 añade [JobEngine.kt](../../experiments/e2c2c-r1/app/src/org/motoprint/e2c2cr1/JobEngine.kt), [LifecyclePolicy.kt](../../experiments/e2c2c-r1/app/src/org/motoprint/e2c2cr1/LifecyclePolicy.kt), una [Activity](../../experiments/e2c2c-r1/app/src/org/motoprint/e2c2cr1/MainActivity.kt) que consulta estado, y copias bajo package propio del gate `OneShot` y exportación. Se reutilizan sin cambios los archivos Core, bridge y adaptador Android de E2-C1/E2-C2A; no se duplica el controlador.
- Se añadieron manifiesto, scripts build/test, pruebas JVM, APK R1, este informe y evidencias R1 (evidencia o artefacto local no incluido). No se modificaron los artefactos anteriores ni Git.

## Causa y solución

En PREP el `Thread` de importación/transferencia capturaba la Activity mediante métodos, vistas y callbacks; al destruirse la pantalla, el worker podía continuar reteniéndola y la nueva Activity no recibía progreso en vivo. R1 usa un coordinador singleton por proceso con `applicationContext`, sin Activity, View ni callback de pantalla. El worker actualiza almacenamiento privado y la Activity lee el estado y el informe una vez por segundo solo mientras está visible; al recrearse vuelve a consultarlos. La notificación de desconexión se recibe con contexto de aplicación durante la vida del proceso.

No se agregó `Service`: la elección mínima no promete que el proceso sobreviva en segundo plano. Si Android lo termina, no se reanuda ni reintenta; en el siguiente arranque `CONFIRMADO` o `TRANSFERENCIA_INICIADA` se interpreta como `INTERRUMPIDO_RESULTADO_INCIERTO`, incluso si no se sabe si llegó a comenzar USB. Si falla el guardado de recuperación, se muestra estado incierto en memoria y la reserva sigue impidiendo reintentos. Si falla `Thread.start`, se registra fallo y el intento permanece consumido. Esta estrategia debe probarse en Android antes de uso físico; la terminación abrupta puede impedir `releaseInterface`/`close` explícitos y el estado físico queda incierto.

## Confirmación, trabajo y persistencia

La ruta normal es botón de revisión → diálogo positivo explícito → `JobEngine.confirmAndStart` → reserva durable de `OneShot` → worker. El botón negativo no llama al gate. La autorización Android de acceso USB es independiente y no inicia impresión; tampoco lo hacen inicio, conexión, importación o recreación. Reserva fallida bloquea el worker; el controlador verifica hash y tamaño del patrón fijo en snapshot privado antes de abrir el backend. Una segunda confirmación y el reinicio no reenvían, mientras se conserven los datos de la app. Borrar datos o reinstalar restablece la reserva: la protección no es inviolable fuera de la app y la APK es depurable.

El primer intento de escritura guarda primero `TRANSFERENCIA_INICIADA`; si esa persistencia falla, la llamada física no se ejecuta. Tras comenzar, fallo de checkpoint detiene la operación y marca resultado incierto. Los checkpoints se guardan cada 65.536 bytes, dos segundos o fin; una muerte entre ellos puede perder los bytes y llamadas posteriores, y una llamada fallida puede haber aceptado bytes no observables. Al final se guardan ID local, estado, bytes leídos y aceptados, llamadas, categoría y detalle. El informe registra versión, SHA de APK, descriptores, hora, apertura, claim, release/close y resultado cuando el almacenamiento lo permite. Si escribir el informe falla, no se garantiza el log detallado. Se separa transmisión USB completa de página observada por el usuario.

El adaptador envuelve excepciones USB con categorías específicas: `PERMISSION`, `OPEN`, `CLAIM`, `WRITE`/USB, `DISCONNECTED` cuando es observable; `SOURCE`, `TIMEOUT`/falta de progreso y `CANCELLED` permanecen diferenciados. La notificación de desconexión se coteja con nombre e ID del objetivo; la desconexión de otro dispositivo no cancela. Si falta identidad se cancela preventivamente y se registra como indeterminada; estas rutas no se han instrumentado en Android. El retorno USB negativo puede indicar varios fallos y no identifica de manera fiable un timeout. Errores al liberar y cerrar se registran por separado y el controlador intenta cerrar tras fallo de release. Un fallo después de iniciar escritura se clasifica como físicamente incierto. La clasificación por persistencia se registra como `PERSISTENCE`.

## Pruebas y auditoría

Pruebas JVM R1 (evidencia o artefacto local no incluido): modelo de recreación antes/durante/después, recuperación conservadora, gate sin confirmación, confirmación duplicada, cancelación de diálogo modelada como ausencia de confirmación, reserva fallida, concurrencia, excepción, no reintento, categorías, filtro lógico de desconexión y exportación fallida. Son pruebas de lógica pura; **no instancian Activity, JobEngine ni SharedPreferences de Android**, no fuerzan `Thread.start` fallido, no simulan realmente muerte de proceso ni prueban el diálogo o callbacks de Android.

Puente simulado (evidencia o artefacto local no incluido) pasó con el PRN real de 1.674.316 bytes: completas/parciales byte a byte, errores USB después de parcial, excepciones claim/release y cierre, desconexión, cancelación, concurrencia y no reintento. Integridad de snapshot (evidencia o artefacto local no incluido) pasó con el PRN, truncamiento, corrupción y mutaciones. El adaptador Android físico y la UI R1 no se ejecutaron en estas pruebas.

El manifiesto (evidencia o artefacto local no incluido) no declara `uses-permission` de red o almacenamiento; USB Host es opcional y solo se exporta la Activity lanzadora. Auditoría del DEX (evidencia o artefacto local no incluido): backend físico y `bulkTransfer` presentes como corresponde; `controlTransfer`, `UsbRequest`, `requestWait`, `setConfiguration`, `setInterface` y bibliotecas nativas ausentes. El desensamblado (evidencia o artefacto local no incluido) corresponde al SHA de la APK R1. Auditar presencia de símbolos no demuestra la ruta de consentimiento: esa ruta se revisó en fuente y lógica parcial. Compilación con SDK 36.1/minSdk24; android.jar 24 no está instalado y la versión R1 no se ejecutó en API24. No hay librerías nativas ni ABI específico, pero compatibilidad de ejecución no está demostrada.

## Plan de validación Android sin impresora — requiere autorización posterior

Preparar una variante instrumentada **separada**, cuyo adaptador físico esté sustituido por un doble y cuyo artefacto no incluya una ruta USB real. Auditar esa separación antes de instalar nada. Con autorización independiente y sin conectar impresora, en API24:

1. Recrear la Activity antes de confirmar; comprobar que cancelar el diálogo no reserva ni abre y que una nueva Activity muestra `PREPARADO`.
2. Confirmar únicamente contra fake; recrear la Activity durante parciales y comprobar progreso recuperado, un solo worker y cancelación disponible; recrear después y comprobar resultado y limpieza.
3. Inyectar errores de persistencia antes de reservar y antes del primer write, fallos de write tras aceptar bytes y excepciones de cleanup; verificar categoría, cierre, incertidumbre y no reintento. Comprobar almacenamiento y exportación fallidos.
4. Terminar el proceso simulado entre checkpoints; reiniciar y verificar estado interrumpido, última muestra, bloqueo del intento y ausencia de `write` automático. Probar rotación, background/foreground y desaparición del proceso. Conservar logs sin datos personales.
5. Comparar hash y bytes con E1-B bajo fake, medir memoria y tiempos en Moto G4 y revisar resultados antes de plantear cualquier prueba real. No aceptar pruebas de esta variante física como sustituto del doble aislado.

## Matriz GO / NO-GO

| Punto | Veredicto |
|---|---|
| Reutilización del controlador y bloqueo de reintento en pruebas JVM | GO limitado a simulación |
| Recuperación de Activity y muerte real de proceso en Android | NO-GO; pendiente instrumentación separada |
| Clasificación USB y cleanup en HAL Android real | NO-GO; revisados estáticamente y simulados |
| Configuración USB activa, compatibilidad ESC/P2/EJL y desconexión previa | NO-GO; límites del [informe PREP](E2C2C-PREP.md) siguen vigentes |
| Instalación/ejecución R1 o impresión física | NO-GO; revisión y autorizaciones posteriores específicas |

Scripts reproducibles en `experiments/e2c2c-r1/tools/` requieren directorios temporales nuevos y el SDK/JDK/Kotlin documentados en E2-C1. Las suites compartidas E2-C2A/E2-C1 usan el PRN verificado y nunca ejecutan `AndroidUsbOperations`. La rama `dev` y el trabajo previo sin confirmar se conservaron; no hubo commits ni cambios de ramas.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
