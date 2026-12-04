# SQLite probe API 24 — auditoría y procedimiento

## Alcance y veredicto

**GO para solicitar autorización de instalación y ejecución controlada de la prueba normal de este probe solamente.** No autoriza instalarlo ahora, inducir corrupción, usar USB físico ni integrar R2. La aplicación no se ha ejecutado en Android y la protección real ante corrupción no está demostrada en el dispositivo.

APK `sqliteprobe.apk`, SHA-256 `8396c81aaa501f8ba66195c906a2c044e0652194e6666febf70faf81e4138841`, package `org.motoprint.e3a.sqliteprobe`, versionCode 1, minSdk 24, targetSdk 28, compileSdk 36. Firma de prueba v2/v3 verificada, certificado SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`. El keystore es efímero y no es identidad estable de distribución.

El manifiesto declara solo la Activity lanzadora, sin permisos, UID compartido, proceso explícito, proveedores, servicios, receptores ni componentes USB; allowBackup=false. La base y el informe están en el almacenamiento privado del package probe. El nombre de base se deriva de UUID validado y no recibe rutas externas; se comprueba que el archivo no exista antes de crearlo. No se abren directorios de E3-A, R1, R2 o Print Bridge ni se comparten datos. No se eliminan, reparan ni abren bases anteriores; cada ejecución crea una nueva tras confirmación. La escritura fuera del almacenamiento privado se limita a la exportación voluntaria del informe con ACTION_CREATE_DOCUMENT. No se incluye ACTION_OPEN_DOCUMENT ni importación de archivos.

## Prueba incorporada

El botón muestra una confirmación. Solo tras aceptarla, el worker crea una base privada nueva mediante el adaptador R3 `SafeAndroidSqlite` con `MODE_NO_LOCALIZED_COLLATORS`, `DatabaseErrorHandler` explícito y `AndroidSqlDriver`. Registra recuperación y metadatos (versiones y objetos de sqlite_master), exige `EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED` y provisiona una simulación explícita. Después exige `PROVISIONED_NO_GENERATION_BLOCKED`, cierra la conexión, reabre esa base en solo lectura con `NO_LOCALIZED_COLLATORS` y vuelve a comprobar `PROVISIONED_NO_GENERATION_BLOCKED`. No crea generación, no importa patrón ni reserva; registra etapas y errores en un informe privado persistente, exportable mediante SAF.

El núcleo conserva la detección estricta de objetos desconocidos. El callback solo marca una señal de corrupción; no implementa eliminación o reparación. `GuardedDriver` bloquea el uso si se activa dicha señal. El driver de reapertura es el de inspección R3 y ejecuta consultas de solo lectura sin una transacción compartida; en este probe la base recién creada está cerrada y no hay otro escritor propio, pero eso no demuestra una instantánea atómica frente a factores externos. No hay código de corrupción inducida en el APK.

## Resultados host y límites

La suite host pasó: nombre válido y rechazo de rutas inyectadas, apertura/provisión/reapertura de SQLite JDBC, estado inicial y provisionado, rechazo de `android_metadata` y otros objetos desconocidos, excepción de transacción, señal de corrupción, fixture corrupto cuyos bytes se preservan y reporte de tipos de causa sin texto privado. Un segundo harness compila el `SafeAndroidSqlite` real contra stubs de Android: verificó los flags de creación/reapertura, invocó los callbacks simulados, comprobó cierre del handle y conservó fixture y sidecar. Esto prueba el contrato del código contra stubs, no el comportamiento real de Android, SQLite, sistema de archivos o sidecars.

La auditoría del APK final encontró paquete independiente, sin permisos ni UID/proceso/proveedor compartido; DEX sin USB, `bulkTransfer`, `AndroidUsbOperations`, Print Bridge, referencias R1/R2, `importGeneration`, `reserve` o ACTION_OPEN_DOCUMENT. Es un análisis estático, no prueba ausencia de rutas reflexivas. El inventario `audit_api.py` contra el XML local del SDK identificó 91 referencias de clase y 174 de método, sin referencias identificadas posteriores a API 24, no resueltas o retiradas. No se dispone de android.jar API 24 ni lint; se compiló con API 36.1. Las APIs y flags se revisaron también en el [código AOSP de Android 7](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android-7.0.0_r1/core/java/android/database/sqlite/SQLiteConnection.java#L327); SAF para exportación existe desde API 19. No se ha verificado ejecución en API 24.

Esta primera prueba no valida carga de BLOBs, importación E1-B, reservas, recuperación de PREPARED ni resistencia real a caídas. Tampoco demuestra que las bases históricas de otras aplicaciones sean nuevas, seguras o puedan recuperarse. Las advertencias host fueron SLF4J sin binding y acceso nativo JDBC bajo JDK 25.

## Procedimiento normal posterior, sujeto a autorización

1. Revisar el APK y confirmar su SHA-256 y package. El APK se instala como paquete distinto, sin desinstalar ni modificar E3-A. Verificar que el instalador no pida reemplazar otro paquete.
2. Con autorización, transferir por un medio aprobado que no utilice USB físico y usar el instalador de Android en el Moto G4 API 24. No se requieren ni se incluyen instrucciones ADB en esta etapa.
3. Abrir el probe, aceptar la prueba solo después de revisar el diálogo. Deben registrarse `stage=new` con `user_version=0` y recuperación EMPTY, `stage=provisioned` con `user_version=1` y PROVISIONED_NO_GENERATION_BLOCKED, y `stage=reopened_read_only` con la misma recuperación. Comprobar los nombres de objetos; no debe aparecer `android_metadata` en esta base nueva.
4. Exportar el informe, cerrar y volver a abrir la app y exportar nuevamente para confirmar persistencia. Registrar versión Android y hash APK. Detener ante cualquier error; no borrar los archivos generados ni intentar cambiar otra aplicación.

## Diseño futuro de corrupción: NO autorizado ni incluido

Crear una herramienta o variante revisable separada que opere solo sobre un fixture privado, recién creado y de nombre único dentro del propio probe; conservar inalterado el original y generar una copia independiente específicamente para el caso de corrupción. Registrar nombres, tamaños y hashes del fixture y sus sidecars antes y después de cada paso. Inducir daño únicamente en la copia cerrada, tras una confirmación y autorización específicas; abrir con handler no destructivo, observar callbacks y errores, cerrar y comparar archivos/sidecars sin eliminarlos ni repararlos. Incluir casos de corrupción al abrir y durante consulta, y un control negativo; abortar si no se puede demostrar que la ruta pertenece al fixture aislado o si hay cambios inesperados. El diseño requiere implementación, revisión y autorización separadas: este APK no realiza ninguna de esas operaciones.

No se utilizó ADB ni se instaló o ejecutó ningún APK. No se modificaron R1/R2, Print Bridge ni datos del Moto G4; no se crearon commits.
