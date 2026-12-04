# E3-A: auditoría y procedimiento propuesto

Estado: NO-GO para instalar o ejecutar hasta completar la revisión indicada abajo. No se ha ejecutado ADB ni Android en esta etapa.

## Aislamiento y compatibilidad

El manifiesto declara paquete `org.motoprint.e3a.diagnostic`, minSdk 24 y targetSdk 28, sin permisos ni características USB; allowBackup está desactivado. El script compila únicamente el núcleo común, AndroidSqlDriver, la actividad y la biblioteca estándar Kotlin; no incluye R1/R2 ni backend físico. Se compila con android.jar 36.1, no con API 24: esto por sí solo no demuestra compatibilidad binaria con API 24. D8 recibe `--min-api 24`. Validar el APK resultante con herramientas estáticas y ejecutar posteriormente en API 24 requiere autorización.

AndroidSqlDriver usa `setForeignKeyConstraintsEnabled` antes de transacciones, `beginTransactionNonExclusive`, `execSQL` con argumentos vinculados (incluye BLOB), `rawQuery` para parámetros escalares y lectura de Cursor, `setTransactionSuccessful` y `endTransaction` en finally. Son APIs anteriores a 24: [SQLiteDatabase](https://developer.android.com/reference/android/database/sqlite/SQLiteDatabase), [Cursor](https://developer.android.com/reference/android/database/Cursor). SAF open/create está disponible desde API 19: [Intent](https://developer.android.com/reference/android/content/Intent). No se ha comprobado cada referencia transitiva Kotlin contra android.jar API 24, ausente localmente. SQLite/PRAGMA y SQLiteDatabase deben probarse en el dispositivo; compatibilidad de API no prueba semántica ni durabilidad.

El repositorio trata excepciones de lectura/escritura y commits ambiguos como bloqueo en memoria; errores fatales se propagan. `quick_check`, versión, esquema, constraints y contenido se validan al recuperar; se mantiene conservador frente a incertidumbre. `SELECT changes()` depende de la conexión de la transacción y debe verificarse en Android real. Las operaciones de importación y lectura son transaccionales. No hay garantía contra pérdida física ni demostración de kill/crash real hasta ensayarla. El uso de un proveedor SAF que cambie el archivo entre lecturas producirá error de comparación; el informe contiene errores que podrían incluir detalles locales.

## Política de estados

La recuperación jamás aprovisiona. Una base versión 0 sin objetos significa únicamente `EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED`, no demuestra ausencia de reservas anteriores. `NONE_CONFIRMED` es una declaración explícita de contexto, no una deducción de ausencia de filas. En este diagnóstico solo declara una sesión experimental nueva, con nombre de base privado aleatorio y sin relacionarla con el historial de otras aplicaciones. Nunca debe interpretarse como diagnóstico de preferencias ajenas. Para integrar una aplicación real hace falta un detector con acceso autorizado a todas las fuentes históricas y evidencia verificable; cualquier fuente ausente, incompleta, corrupta, no reconocida o inaccesible es UNKNOWN y bloquea. Preferencias que acrediten reserva consumida son INCOMPATIBLE y bloquean. No existe migrador en esta etapa; una migración interrumpida o sin marcador de finalización verificable debe bloquear, sin reinicialización automática.

PREPARED recuperado queda en cuarentena; RESERVED o STARTED recuperado es incierto y consumido, sin reintento; un terminal permanece consumido. Una base incompatible, esquema parcial o datos inconsistentes se bloquean. Una base provisionada sin generación también se bloquea. No se destruyen datos ni se reescribe el historial.

## Pruebas y pendientes

La suite host anterior y la repetición E3-A cubren bloqueos de enum UNKNOWN/INCOMPATIBLE, base vacía e incompatible, corrupción, importación interrumpida y transacciones antes/después de commit, estados PREPARED/RESERVED/STARTED y conexiones independientes. No implementa un lector de preferencias históricas ni un protocolo de migración y por tanto no prueba preferencias reales consumidas ni migración real interrumpida. Esto requiere diseño e implementación específicos antes de cualquier integración; no se puede inferir desde la suite.

El prototipo registra tiempos y muestras de heap, verifica el hash esperado y comparación byte a byte, fragmentos, reserva y rechazo de reintentos, además de recuperación con otra conexión. Riesgos pendientes para auditoría: operaciones y lectura SAF en hilo principal (ANR), lectura completa en memoria, falta de persistencia del informe ante cierre de proceso y ausencia de prueba de reinicio real. La recuperación con otra conexión no simula muerte de proceso. El archivo E1-B de entrada debe obtenerse de la evidencia autorizada y verificar su longitud 1.674.316 y SHA-256 `75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e`.

## Procedimiento posterior propuesto, aún no autorizado

1. Revisar fuente, manifiesto, firma, dependencias y APK; resolver los pendientes y validar API 24. Registrar SHA-256 del APK y del patrón.
2. Tras autorización específica, instalar solo el paquete independiente en un emulador Android 7.0 API 24; conservar datos de aplicaciones existentes. No conectar ni usar USB físico.
3. Abrir diagnóstico, declarar la sesión nueva y seleccionar el PRN E1-B mediante SAF. Comprobar 103 fragmentos, longitud, hash y reconstrucción, recuperación y bloqueo de reintento; exportar informe mediante SAF.
4. Ensayar reinicio de proceso y fallos controlados solo con un diseño de diagnóstico revisado que permita reabrir la base elegida sin modificarla. Registrar versión exacta Android, tiempos, memoria, errores y resultado; no extrapolar a hardware o impresión.
5. Detener ante errores o incertidumbre. R2 requiere una decisión separada.

## Resultado host de esta etapa

`experiments/e2c2c-persistence/tools/test.sh` terminó con código 0 usando el PRN E1-B localizado en `${TMPDIR}/e1b-evidence.GsYPaf/e1b-1.prn`. Pasaron 103 fragmentos y reconstrucción, reserva concurrente única, 35 inyecciones de fallo transaccional, 10 fallos de importación, corrupción, reapertura y conexiones independientes. MemoryProbe JVM: heap muestreado 12.355.104 bytes inicial, 14.705.968 tras importación y 18.900.272 tras snapshot; no son picos ni miden memoria nativa o Android. Hubo advertencias de SLF4J sin binding y de acceso nativo de JDK 25. El adaptador compiló contra API 36.1.

APK construido y firmado para diagnóstico; SHA-256 `90fb53a41e9c3d8466fce890d4127412d10e448c9f37558829715720bc441fd4`. La clave de firma es efímera de pruebas y no sirve como identidad estable de distribución. No se instaló ni se ejecutó.

La inspección estática con `aapt dump permissions` no encontró permisos declarados. El único DEX contiene el adaptador y repositorio y no contiene referencias textuales a `bulkTransfer`, `AndroidUsbOperations` ni a las clases Android USB buscadas. Esta búsqueda no demuestra comportamiento en ejecución ni descarta todas las llamadas indirectas o reflexivas.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
