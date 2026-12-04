# E2-B — Apertura controlada USB: revisión previa a hardware

**Estado: APK compilada; pendiente de revisión humana y de prueba física.** No se instaló ni ejecutó en Moto G4 y no se conectó a la impresora durante esta fase. E2-B no demuestra todavía que el sistema permita reclamar la interfaz. No avanzar a E2-C con esta evidencia.

## Alcance y trazabilidad

E0, E1-A y E1-B cuentan con informes en este repositorio; E1-B validó generación local, no transporte USB. Se revisaron el código y evidencias estáticas E2-A disponibles. No se encontró aquí el informe de resultados E2-A ni el diagnóstico exportado del teléfono: se acepta provisionalmente la observación proporcionada de interfaz Printer bidireccional y permiso concedido, pendiente de cotejar con ese diagnóstico. E2-B requiere VID `04B8`, PID `005E`, clase de dispositivo 0 o 7, e interfaz única con id 0, alterna 0, clase 7, subclase 1 y protocolo 2. Si no coincide, falla de forma conservadora; no cambia configuración ni alterna. Esto puede rechazar un dispositivo válido si sus descriptores reales difieren.

La app independiente `org.motoprint.e2b` requiere API 24; ofrece botones separados para solicitar permiso USB oficial y ejecutar la prueba. Se exige un único dispositivo coincidente y permiso confirmado. Cada ejecución obtiene una conexión nueva con `openDevice`, intenta `claimInterface(..., false)` y registra el resultado; si se reclamó, intenta liberarla y siempre intenta cerrar en `finally`, incluso si falla la liberación. Las excepciones y desconexiones se registran; no hay reintentos automáticos. El informe de sesión se puede exportar mediante el selector de documentos local. Los eventos están en memoria hasta exportarlos: cerrar el proceso pierde lo no exportado. El informe contiene las observaciones hasta el momento de pulsar exportar; el resultado posterior de la exportación aparece solo en pantalla.

## Artefacto y evidencia

- APK: e2b-debug.apk (evidencia o artefacto local no incluido).
- SHA-256: `306280423ed15e902fbb0ad852dcbe2de3d860c450cea4898a8523ef640cc571`.
- Firma de diagnóstico local generada en la compilación; no es una firma de producción y la clave temporal no es estable para futuras compilaciones. APK depurable, sin backup.
- Compilación (evidencia o artefacto local no incluido), pruebas (evidencia o artefacto local no incluido), y demás auditorías en e2b-evidencia (evidencia o artefacto local no incluido).
- Pruebas host con dobles: selección, ausencia de permiso, desconexión, fallo de apertura y reclamación, liberación, excepciones y repetición. No sustituyen una prueba Android ni simulan todos los fallos del controlador.
- Se auditan código y DEX por símbolos de transferencia prohibidos y bibliotecas nativas. La búsqueda estática no demuestra por sí sola todo el comportamiento en ejecución.

## Permisos y superficie

El manifiesto no declara permisos Android `uses-permission`, ni acceso de red o almacenamiento. Declara USB host como característica opcional. El permiso de dispositivo USB es una autorización temporal que Android solicita al usuario mediante `UsbManager.requestPermission`; no es un permiso global del manifiesto. La exportación usa el selector del sistema, sin permiso general de almacenamiento. La actividad lanzadora está exportada; no hay filtros de conexión USB automática. El permiso USB no implica autorización para imprimir.

## Procedimiento propuesto tras revisión humana

1. Confirmar el hash de la APK y cotejar el diagnóstico exportado E2-A con los criterios anteriores. Mantener Print Bridge detenido temporalmente, sin modificarlo. Preparar el adaptador OTG y el destino local del informe.
2. Solo tras autorización humana para la prueba física, instalar manualmente la APK en Moto G4 usando el método habitual del usuario; abrir E2-B. Conectar la Epson por OTG, solicitar permiso mediante el botón y aceptar únicamente si Android muestra el dispositivo esperado.
3. Pulsar una vez la prueba, observar apertura, reclamación, liberación y cierre; repetir una vez por acción explícita y exportar el informe. No se envían datos. Ante excepción, desconexión o reclamación fallida, detener y conservar el informe; no forzar el controlador.
4. Desconectar OTG, desinstalar manualmente «Moto Print E2-B» desde Android (esto elimina sus datos privados) y conservar o borrar el informe exportado según se decida. Si se usó ADB manualmente, `adb uninstall org.motoprint.e2b` elimina solo esta app. Reactivar Print Bridge de la manera habitual si se desea. La desinstalación no elimina exportaciones hechas fuera de la app.

## Riesgos y gate

La reclamación puede fallar por competencia de otro controlador o aplicación, permiso o desconexión; la detención de Print Bridge fue indicada por el usuario pero no se verificó. Una desconexión concurrente puede hacer fallar liberación o cierre; el log documenta los intentos, no garantiza el estado físico del controlador. La devolución `false` de release, una excepción, o ausencia de cierre registrado requieren investigación. La prueba se ejecuta en el hilo de interfaz y podría bloquear temporalmente la pantalla si el sistema USB se bloquea.

**GO para considerar E2-B físicamente validado:** revisión humana previa, correspondencia de descriptores y permiso; dos ejecuciones explícitas con apertura, reclamación y liberación exitosas y cierre registrado, sin desconexiones ni errores, e informe exportado revisado. **NO-GO:** cualquier discordancia, permiso ausente, reclamación/liberación fallida, excepción, desconexión o cierre no confirmado; no usar fuerza ni continuar a E2-C. Un GO de E2-B no autoriza transferencia ni impresión.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
