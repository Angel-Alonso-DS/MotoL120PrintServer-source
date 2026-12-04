# E3-A-R3 — SQLite Android 7, conservación y bloqueo

## Veredicto: NO-GO para actualizar en el Moto G4

El APK de revisión está construido pero no instalado. La continuidad con una base histórica bloqueada sigue deshabilitada. La implementación no demuestra todavía el aislamiento exigido para habilitar una excepción separada y la protección del callback ante corrupción no se ha ejecutado con SQLite de Android. No debe usarse la base histórica, borrarse ni migrarse automáticamente.

## Causa y alcance

La causa sigue siendo una hipótesis de alta confianza, no una observación directa del archivo del Moto: Android 7 crea `android_metadata` al abrir SQLite con colaciones localizadas. La cuenta estricta de objetos del núcleo ve esa tabla y clasifica la base como INVALID_OR_UNKNOWN_BLOCKED. El informe anterior no mostró el valor ni los objetos y una excepción de SQLite puede producir el mismo resultado. La evidencia de Android 7 está en [SQLiteConnection.open](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-7.0.0_r1/core/java/android/database/sqlite/SQLiteConnection.java#L194) y [setLocaleFromConfiguration](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-7.0.0_r1/core/java/android/database/sqlite/SQLiteConnection.java#L327).

`SafeAndroidSqlite.create` usa MODE_PRIVATE | MODE_NO_LOCALIZED_COLLATORS y un DatabaseErrorHandler explícito; `readOnly` usa OPEN_READONLY | NO_LOCALIZED_COLLATORS y el mismo tipo de handler. Todas las rutas E3-A pasan por ellos. El handler solo marca `CorruptionSignal`; no cierra, borra, recrea ni modifica archivos. Una señal comprobada antes/después de la operación bloquea el driver, incluso si el framework volviera de su reintento de apertura. Android 7 puede volver a intentar abrir tras llamar al handler; la señal impide utilizar el resultado como sano. Esto es una propiedad de la implementación y no una prueba de que el filesystem o SQLite Android no modifiquen ningún archivo auxiliar en toda circunstancia. El handler predeterminado de Android sí puede borrar archivos al detectar corrupción: [AOSP DefaultDatabaseErrorHandler](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-7.0.0_r1/core/java/android/database/DefaultDatabaseErrorHandler.java#L49).

No se elimina ni se ignora `android_metadata` si ya existe; las comprobaciones estrictas de versión y objetos del núcleo no se modificaron. El flag debe usarse de manera coherente en aperturas posteriores. No se garantiza compatibilidad con bases creadas previamente con colaciones localizadas; permanecen bloqueadas. SQLite de Android y el callback de corrupción siguen pendientes de validación posterior en condiciones autorizadas.

## Inspección y diagnóstico

Las bases existentes se abren con OPEN_READONLY, sin localized collators y con handler no destructivo. El driver de inspección rechaza `exec`; usa consultas SELECT/PRAGMA. Se registran etapa, esperado/obtenido, versión de esquema esperada, PRAGMA schema_version y user_version, nombres limitados de objetos y tipos de excepción/causas; no se registran filas ni bytes del patrón. Los nombres están limitados y caracteres especiales se sustituyen, por lo que no son una copia forense literal del catálogo. Si la apertura o una consulta falla, se registran las causas disponibles; no pueden recuperarse PRAGMA o nombres de una base ilegible. Si el propio diario falla, no se garantiza la evidencia.

La inspección usa consultas sin una transacción de lectura compartida y no constituye una instantánea atómica. Su resultado observado queda en el informe; para autorización, `Work.scan` trata toda base histórica no perteneciente a la sesión activa como INVALID_OR_UNKNOWN_BLOCKED, incluso si la lectura observó PREPARED o terminal. El valor de la interfaz indica bloqueo conservador, no demuestra corrupción. Esta decisión puede bloquear indefinidamente incluso bases válidas y es deliberada. El R3 no habilita continuidad excepcional.

## Diseño de continuidad, aún deshabilitado

La declaración ordinaria jamás omite una base bloqueada. Un procedimiento futuro necesitaría: inventario y evidencia de solo lectura de cada base anterior; selección humana separada y explícita de una prueba nueva; identificación inequívoca de los archivos preservados; creación exclusiva de una base privada de nombre nuevo; ninguna apertura, ATTACH, copia de filas, snapshot ni reserva de las bases antiguas por la sesión nueva; y bloqueo ante cambios de inventario, errores, corrupción o compromisos ambiguos. Se necesitarían pruebas de aislamiento con conexiones y procesos independientes, incluidos fallos e interrupciones, y validación de preservación de archivo y sidecars con Android API 24. Todavía no existe esa autorización ni esa demostración en esta entrega. No se permite eliminar la base ni simular ausencia de reserva a partir de que esté vacía.

## Pruebas host y límites

Las suites del núcleo y diagnóstico terminaron con código 0 usando E1-B (1.674.316 bytes, 103 fragmentos). Incluyen base sin metadatos, tabla android_metadata como objeto desconocido y rechazo, otro objeto desconocido, fichero corrupto JDBC cuyos bytes no cambiaron en la prueba, señal de corrupción y bloqueo del wrapper, fallo de transacción antes/después de commit, interrupción de importación, reapertura JDBC, sesión previa bloqueada, separación de snapshots entre repositorios, provisión explícita y reserva única. El callback Android y el driver de solo lectura Android no se ejecutaron en host; la prueba JDBC no demuestra preservación en Android ni la conservación de todos los sidecars. Warnings: SLF4J sin provider, acceso nativo SQLite con JDK 25 y contención temporal hsperfdata.

## APK y revisión estática

APK `e3a-r3-diagnostic.apk`, SHA-256 `021982ed00b51c6ca80b07f4a0e00c18a867d55a7fa90a98231e240bee2c5f3d`. Package independiente `org.motoprint.e3a.diagnostic`, versionCode 3, minSdk 24, targetSdk 28, compileSdk 36. Firma v2/v3 verificada y certificado igual al APK anterior. Sin permisos declarados; no se encontraron referencias DEX a USB/bulkTransfer/AndroidUsbOperations, Print Bridge ni R1/R2. `audit_api.py` comparó el DEX con metadatos SDK locales: 103 clases y 216 métodos, cero referencias identificadas como posteriores a API 24, no resueltas o retiradas. No hay SDK API 24 ni lint instalados y no se ejecutó código Android; esto no cubre reflexión ni semántica de runtime.

No se usó ADB, no se instaló ni ejecutó APK en Android, no se modificó el dispositivo ni se integró R2. Conservar cambios para revisión, sin commit.
