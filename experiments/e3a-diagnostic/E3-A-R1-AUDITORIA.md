# E3-A-R1 — diagnóstico aislado, revisión para API 24

## Veredicto y alcance

**GO para solicitar autorización de una prueba controlada exclusivamente del diagnóstico**, con los límites de esta auditoría. No autoriza instalación ahora, impresión, transferencia USB ni integración con R2. Android real y muerte de proceso no se ejecutaron en esta etapa. La revisión no es una certificación exhaustiva de API ni de durabilidad física.

## APK y aislamiento

APK: `e3a-r1-diagnostic.apk`; SHA-256 `72647d2d97213ca41f2f1372efe629e5c60f679690570bf3f9be0a479fc2128e`. Firma de prueba v2/v3 verificada; la clave generada en cada build es efímera, por lo que otra compilación no actualiza necesariamente esta instalación. Package `org.motoprint.e3a.diagnostic`; minSdk 24, targetSdk 28, compileSdk 36.1; allowBackup=false. El manifiesto solo declara la actividad lanzadora y ningún permiso, servicio, receptor o proveedor. El APK no incorpora bibliotecas nativas. `aapt` y `dexdump` sobre el APK final no encontraron USB, `bulkTransfer`, `AndroidUsbOperations`, Print Bridge ni referencias a los módulos e2c1/e2c2. El build incluye únicamente código E3-A, núcleo SQLite, AndroidSqlDriver y Kotlin stdlib; R8 reduce el código alcanzable. El análisis por cadenas y referencias no descarta reflexión ni prueba comportamiento en runtime.

Las bases tienen nombres aleatorios en `Context.openOrCreateDatabase` del package privado; el registro usa `filesDir`, también privado. No hay apertura de dispositivos, backend de transporte o transmisión automática en el código fuente incluido. La copia del APK puede instalarse mediante el instalador de Android solo después de autorización específica; no se usarán ADB ni USB durante esta etapa.

## Auditoría API

Se compila contra `android-36.1/android.jar` y R8 con `--min-api 24`, reglas de conservación explícitas para la Activity y sin obfuscación. Estos ajustes por sí solos no prueban compatibilidad. No hay SDK API 24 ni lint disponibles localmente. `tools/audit_api.py` analiza los tipos y las tablas de campos y métodos de todos los DEX del APK, y los contrasta con `platforms/android-36.1/data/api-versions.xml` incluyendo padres registrados en ese XML: 96 referencias de tipos de plataforma y 194 de métodos, ninguna posterior a 24, ninguna sin resolver y ninguna indicada como retirada en 24. No aparecieron campos de plataforma en la tabla final. Antes de R8 se detectaron 124 referencias posteriores a API 24, principalmente en partes de stdlib relacionadas con `java.nio.file` y `java.time`; la reducción las eliminó del DEX final. No se presupone que fueran alcanzables.

El cotejo de miembros es un inventario y no hace análisis de flujo, reflexión, recursos ni de APIs invocadas con propietario de clase propia heredadas del framework. Una revisión adicional de 38 referencias en MainActivity y Work no encontró ninguna posterior a 24; una sobrecarga heredada `ViewGroup.addView` no se resolvió automáticamente, pero está disponible desde versiones anteriores. No se dispone de lint ni una plataforma `android-24` para cotejar las clases del sistema, y las referencias indirectas y las rutas de R8 requieren prueba de ejecución. Las constantes SAF no siempre aparecen como referencias de campo porque el compilador las incorpora: `ACTION_OPEN_DOCUMENT` y `ACTION_CREATE_DOCUMENT` existen desde API 19. Véanse [Intent](https://developer.android.com/reference/android/content/Intent), [SQLiteDatabase](https://developer.android.com/reference/android/database/sqlite/SQLiteDatabase) y [Cursor](https://developer.android.com/reference/android/database/Cursor).

El driver utiliza transacciones no exclusivas (desde API 11), vinculación de parámetros `execSQL` incluyendo BLOB, consultas con Cursor, claves foráneas y `endTransaction` en `finally`. El núcleo usa `quick_check`, `user_version`, controles de esquema y fragmentos y bloqueo ante error/commit ambiguo. Deben validarse en Android real la semántica de `SELECT changes()`, SQLite/PRAGMA, errores de E/S, R8 y el proveedor SAF. Una prueba de otra conexión no equivale a caída de proceso ni de alimentación.

## Ejecución y evidencia

SAF, SQLite, comparación y exportación se ejecutan en un ejecutor serial sin retener la Activity. Una recreación de Activity no cancela ni reinicia el trabajo en curso; al morir el proceso no se reintenta. Cancelar el selector anula la declaración sin crear sesión. La declaración se conserva en `onSaveInstanceState` durante la recreación, pero no autoriza ninguna ejecución automática tras muerte de proceso. El snapshot del núcleo ocupa una copia de 1.674.316 bytes; la comparación relee SAF por bloques de 16.384 bytes con dos buffers y comprueba igualdad exacta, longitud, hash y 103 fragmentos. No se crean dos copias completas adicionales. El proveedor se abre dos veces; si cambia o falla, se bloquea. Se guardan muestras de heap y duración, no picos de memoria ni memoria nativa.

El diario privado es append-only y cada evento usa `FileDescriptor.sync`. Se exporta mediante SAF en el worker y puede exportarse después de reiniciar. Distingue hechos SQLite confirmados, errores y observaciones diagnósticas; el diario no es autoridad sobre la reserva. La inspección de recuperación abre bases existentes y presenta el estado durable separado del estado de memoria y del informe. Si no se puede registrar la identidad de sesión no se crea la base; si falla el diario antes de reservar se detiene; si falla después, no altera ni libera la reserva y se debe inspeccionar la base. Si se pierde un evento entre commit y registro, la base sigue siendo autoridad. Un fallo de exportación se registra si el diario está disponible y no modifica la base. No hay garantía de supervivencia a pérdida de energía de todos los dispositivos ni se ha inyectado muerte real de proceso.

## Provisión y migración

La acción de provisión requiere una declaración humana expresa, crea solo una base experimental de este package y no deduce autorización de una base vacía. La recuperación no aprovisiona. `PREPARED` recuperado queda en cuarentena; `RESERVED`/`STARTED` es incierto y consumido; datos incompatibles, incompletos o desconocidos bloquean. La declaración no acredita ausencia de reservas de otras aplicaciones.

Antes de integrar con R2 es **obligatorio** diseñar y probar la identificación de todas las fuentes heredadas, preferencias con reserva consumida, estado incompleto/corrupto y marcadores de migración interrumpida, con bloqueo por defecto. Este diagnóstico no lee preferencias de R1/R2 ni implementa esa migración.

## Comprobaciones host

La suite del núcleo pasó con PRN E1-B: longitud 1.674.316, 103 fragmentos, comparación completa, reserva única, recuperación, corrupción, conexiones independientes, 35 fallos transaccionales y 10 fallos de importación. La suite `tools/test.sh` de E3-A pasó comparación acotada, persistencia/exportación del diario, fallo de diario después de la reserva con estado durable RESERVED, fallo SQLite antes de commit e importación truncada. Se usó SQLite JDBC, no SQLite Android. Advertencias: SLF4J sin proveedor y carga nativa bajo JDK 25. Activity, SAF, SQLite Android, interrupciones reales y APK reducido no se han ejecutado en Android.

## Procedimiento futuro, sujeto a autorización posterior

1. Revisar APK y cotejar su SHA-256 con el indicado; comprobar también el PRN E1-B: 1.674.316 bytes y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`.
2. Con autorización, transferir el APK al Moto G4 por un medio aprobado que no use USB físico e instalar únicamente este package con el instalador de Android. No borrar ni alterar datos de otras aplicaciones. No realizar transferencias a impresora.
3. Abrir la aplicación, declarar explícitamente la sesión experimental y seleccionar el patrón por SAF. Esperar el resultado, inspeccionar recuperación y exportar el informe. Verificar 103 fragmentos, hash, igualdad y bloqueo del reintento. Un resultado `INTERRUPTED_UNCERTAIN` tras RESERVED/STARTED es el esperado y no autoriza reintentar.
4. Reiniciar la aplicación, pulsar inspección y exportar de nuevo; comprobar que se mantiene la evidencia y que la reserva continúa bloqueada. Registrar versión Android, hash APK, resultado, tiempos y muestras de memoria. El cierre en un punto transaccional concreto no está automatizado; no afirmar que se ensayó si no se controla y documenta.
5. Ante error o discrepancia, detener y conservar el informe y la base. No pasar a R2 sin una revisión y autorización separadas.
