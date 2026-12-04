# E2-P2 — Resultado del diagnóstico USB físico

**Veredicto: PASS**, según los resultados de capturas comunicados por el usuario y las comprobaciones ADB posteriores. Las capturas originales no fueron entregadas en esta conversación; los eventos USB no se observaron independientemente por ADB.

## Preflight e instalación

En `dev`, el APK local medía 29075 bytes y su SHA-256 era `9fd7b1a3ec0d80aaadbc1c875e8e06a07cd0b580af876f12655b02cce28b9d92`. Manifiesto: `org.motoprint.e2p2`, versionCode 1, versionName 0.1, minSdk 24, targetSdk 28. Certificado SHA-256 `<HUELLA_CERTIFICADO_LOCAL>`, firmas v2/v3 verificadas. Aplicación depurable.

ADB confirmó Moto B en `${SERIAL_ADB}`, API 24, usuario activo 0 y usuarios 0 y 10. E2-P2 no aparecía previamente instalado ni retenido para ninguno. El sistema de impresión no informó trabajos activos; el usuario confirmó ausencia de trabajo concurrente conocido y control exclusivo. La reserva E2-D1 estaba consumida.

El primer intento de instalación desde el entorno restringido terminó con exit 1 al no arrancar ADB; se conserva su salida completa (evidencia o artefacto local no incluido). Posteriormente **el usuario comunicó** una instalación manual desde NixOS con `Success`, ruta `${RUTA_APK_ANDROID}/org.motoprint.e2p2-1/base.apk`, hash esperado y códigos de lectura `0 0`. El agente no repitió la instalación.

## Identidad instalada: verificación ADB directa posterior

La consulta de solo lectura confirmó la misma ruta y SHA-256 `9fd7b1a3ec0d80aaadbc1c875e8e06a07cd0b580af876f12655b02cce28b9d92`, versionCode 1, versionName 0.1, minSdk 24, targetSdk 28 y UID <ID_LOCAL>. Package Manager informa `installed=true` para los usuarios 0 y 10; `stopped=false` para 0 y `stopped=true` para 10. El hash se calculó en el host mediante `adb exec-out cat .../base.apk | sha256sum`, pues Android no disponía de `sha256sum`.

## Interacción manual comunicada por el usuario

El usuario informó una enumeración, solicitud de permiso y una sola sesión diagnóstica. Transcripción de los resultados observados en sus capturas:

```text
usb_host=DISPONIBLE
dispositivos=1
dispositivo=VID=04B8 PID=<ID_LOCAL>E clase=0
interfaz=id=0 alterna=0 clase=7 subclase=1 protocolo=2
endpoint=direccion=0x83 tipo=2 paquete=64
endpoint=direccion=0x04 tipo=2 paquete=64
seleccion=interfaz=0 alterna=0 endpoint=0x04
permiso_resultado=CONCEDIDO_VERIFICADO
permiso_actual=CONCEDIDO
open=OK
claim=OK
release=OK
close=OK
estado=DIAGNOSTICO_COMPLETADO
```

Los descriptores y la selección comunicados coinciden con la Epson esperada: un dispositivo y un endpoint bulk OUT 0x04/64 en la interfaz requerida. El endpoint 0x83 adicional es de entrada y no contradice el selector. `permiso_actual=CONCEDIDO` es el resultado comunicado de la comprobación de permiso de la aplicación, diferenciado de la recepción del broadcast. La variante previamente auditada usa `force=false`; la captura comunicada informa `claim=OK` y no incluye un campo independiente para force. No se informaron errores ni desconexiones.

## Conservación y limitaciones

ADB verificó la presencia de Print Bridge y los paquetes diagnósticos anteriores. Los hashes actuales de sus APK base están en evidencia ADB (evidencia o artefacto local no incluido). E2-D1 y E2-D1 test coinciden con hashes históricos disponibles; para los demás, la presencia y hashes actuales por sí solos no prueban identidad histórica. Print Bridge tiene además APK divididos no cotejados. La lectura del marcador E2-D1 en usuario 0 confirmó `used=true`, `runs=1`, `state=SIMULACION_COMPLETADA` y `error=null:OK`. No se accedió a datos privados del usuario adicional.

`close=OK` significa que la llamada terminó sin excepción en la aplicación; no prueba absolutamente el estado interno del kernel. La evidencia de interacción es una transcripción del usuario, no capturas originales ni observación directa del agente. El diagnóstico y el permiso no se repitieron. La variante auditada no realiza transferencias; esta prueba no valida impresión, entrega de datos, duplicados o recuperación.

## Siguiente etapa

Diseñar y verificar la integración de reserva, rechazo de duplicados y recuperación antes de considerar transmisión física. Toda transferencia o impresión requiere evaluación y autorización independientes; no avanzar automáticamente.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.

> Las rutas de esta versión usan parámetros o marcadores; la evidencia operativa original se conserva solo localmente.
