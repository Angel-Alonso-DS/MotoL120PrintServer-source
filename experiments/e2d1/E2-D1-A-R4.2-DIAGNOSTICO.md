# E2-D1-A-R4.2 — Diagnóstico de FileNotFoundError

## Causa y corrección

El paso 18 (`original-app-apksigner`) intentó ejecutar un programa llamado literalmente `A`. `run_r4_readonly.py` pasaba `apksigner="APKSIGNER_JAR"`, una cadena, a `build_preflight_steps`, que espera una tupla de argumentos. En `r4_live_preflight.py`, la expresión `(*apksigner, "verify", ...)` descompuso la cadena en caracteres; `spec.argv[0]` quedó como `A`. Por eso el adaptador no reconoció el marcador `APKSIGNER_JAR` y `subprocess.run(spec.argv, ...)` intentó localizar el ejecutable `A`, produciendo `FileNotFoundError`. No es una fixture ausente ni una ruta de APK mal construida. El JSON 18 conserva la excepción pero no el argv; la operación exacta se deduce del código y se reproduce con la regresión.

Se corrigió únicamente el argumento del adaptador a `apksigner=("APKSIGNER_JAR",)`. Así el marcador ocupa un argumento y `record` lo sustituye por `java -jar ${HOME}/Android/Sdk/build-tools/36.0.0/lib/apksigner.jar`. El error ocurrió antes de ejecutar ese verificador: esta corrección no demuestra que Java, el JAR o los APK sigan disponibles ni que sus firmas sean válidas.

## Regresión y pruebas host

`test_readonly_entrypoint_resolves_apksigner_and_stops_on_local_error` ejecuta `main` con respuestas simuladas, verifica el argv de Java en el paso 18, simula `FileNotFoundError` local y comprueba salida 1, registro de error y ausencia de pasos posteriores. Antes de la corrección el argv empieza por `A` y la prueba falla. Las pruebas existentes inyectan exit 19 en cada uno de los 31 pasos y comprueban que no se invoca ninguno posterior; incluyen pasos ADB. También se validan errores de contenido y estados de tubería mediante las pruebas host existentes. No se ejecutó ADB.

`python3 -m unittest discover -s experiments/e2d1/tools -p 'test_*.py' -v`: **39 pruebas, OK**. Se volvieron a aplicar los validadores a los JSON 01–17 conservados, sin conexión al dispositivo: los 17 pasaron. La prueba de error local usa un ejecutor simulado; no demuestra disponibilidad real de los ejecutables.

## Revisión de evidencia 01–17

Fuente: `evidencias/e2d1a-r41-reconexion-20261201-201438/`; no se modificó. Todos registran exit 0 y stderr vacío, pero se revisaron también las salidas:

- 01–05: un dispositivo esperado en estado `device`, versión ADB 35.0.2, API 24, build `<BUILD_LOCAL>`, usuarios 0 y 10, con usuario 0 en ejecución. Es una observación de ese momento.
- 06–11: rutas y metadatos de ambos paquetes coinciden con las expectativas del coordinador, incluidos UID, versiones y presencia instalada para ambos usuarios. Los SHA-256 de los APK instalados coinciden; tanto ADB como `sha256sum` registran exit 0 en las dos tuberías.
- 12–14: inventarios enmarcados completos y con conteos coherentes: `shared_prefs` vacío, `files` con `informe.txt` de 501 bytes y directorio de test sin entradas según el colector. Son resultados dentro del alcance y permisos del colector.
- 15: contenido registrado igual al informe R2 conservado; la línea base se comprueba por tamaño y SHA-256 antes de construir el plan.
- 16: la evidencia contiene solo el encabezado de `ps`; el adaptador filtró los demás procesos y habría conservado líneas cuyo último campo fuese exactamente uno de los dos nombres de paquete. Esto respalda únicamente que no se conservaron coincidencias exactas en esa captura. El validador exige salida no vacía, no ausencia de procesos, y el filtrado no permite auditar la salida original completa ni descartar nombres de procesos derivados.
- 17: SHA-256 del APK original local de aplicación coincide con el esperado. No verifica su firma ni la disponibilidad actual del archivo.

El registro 18 contiene la excepción local. Los pasos 18–31 no completaron sus verificaciones; los metadatos, firmas y auditorías restantes no pueden darse por aprobados. Según la evidencia y el contexto, no se ejecutó instalación ni instrumentación.

## Condiciones para repetir el preflight

En una ejecución posterior y expresamente autorizada, confirmar primero que el dispositivo y el entorno siguen siendo los previstos, que ADB está disponible, y que existen el colector, informe R2, APK R1, ambos APK originales, `java`, `apksigner.jar`, `aapt`, `sha256sum` y Python. Comprobar las rutas y hashes actuales mediante el propio preflight; los resultados anteriores son una instantánea y no sustituyen la repetición. Aclarar si se requiere demostrar ausencia de procesos: el chequeo 16 actual no la impone. Usar un directorio de evidencia nuevo e inexistente para preservar registros anteriores, por ejemplo:

```sh
python3 experiments/e2d1/tools/run_r4_readonly.py --evidence experiments/e2d1/evidencias/<directorio-nuevo>
```

El adaptador es de solo lectura y se detiene en el primer error; no autoriza instalación ni instrumentación. Revisar cada resultado y su alcance, incluidos ambos estados de las tuberías, y exigir los 31 pasos completos antes de cualquier decisión posterior.

## Veredicto

**NO-GO para dar por aprobado el preflight completo o continuar con acciones posteriores**: la ejecución anterior se detuvo en 18 y los pasos restantes no se han observado. La corrección local y sus pruebas host están listas para una repetición separada y autorizada; no se ejecutó automáticamente el coordinador en Moto B.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
