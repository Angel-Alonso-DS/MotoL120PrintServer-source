# E2-D1-A-R4.1 — validación integral del preflight

**Resultado: fase A GO limitada a pruebas locales; fase B NO-GO porque ADB no enumeró Moto B.** No se verificaron API, paquetes, hashes instalados o datos durante este intento. No se realizó instalación, actualización ni prueba instrumentada.

## Causa y corrección

El intento anterior interpretó mal `.` y `..` por una expresión regular mal escapada en lógica temporal, no por un fallo de ADB. Se añadieron [r4_inventory.py](tools/r4_inventory.py) y [collect_inventory.sh](tools/collect_inventory.sh): el recolector emite registros BEGIN/ENTRY/END con token, sección, estado y número de entradas; una salida vacía, parcial, con errores o conteo incoherente no es PASS. La salida de directorio vacío debe contener un END explícito con cero entradas. El parser histórico procesa estrictamente `ls -la` y excluye solo `.` y `..` después de verificar ambas entradas; no se usa como formato preferido para la adquisición nueva. El recolector rechaza nombres que no puede codificar sin ambigüedad, no sigue enlaces simbólicos y opera en solo lectura.

[r4_live_preflight.py](tools/r4_live_preflight.py) define pasos diferidos y validadores de serial, entorno, rutas, UID, versiones, hashes, firmas, inventarios e informe; [run_r4_readonly.py](tools/run_r4_readonly.py) conecta ese coordinador con comandos de lectura y conserva un registro por paso. No ejecuta nada al importar el módulo. En la verificación de hashes instalados se registran por separado los códigos de ADB y `sha256sum`; se requiere que ambos sean cero y que el hash coincida. No se emplea el resultado de un hash de entrada vacía como evidencia de un APK.

## Pruebas locales y parada

`python3 -B -m unittest -v test_adb_devices test_r4_inventory test_collect_inventory test_r4_live_preflight`, en `experiments/e2d1/tools`, terminó exit 0: **38 pruebas OK**. Salida completa (evidencia o artefacto local no incluido). Cubren espacios/tabuladores en `adb devices`, offline/unauthorized/múltiples, directorio vacío, `one-shot.xml`, informe, PRN, temporales, archivo oculto y enlace, nombres no seguros, salida vacía o truncada, errores ADB/remotos, identidad/hash/certificado/UID/versión/ruta y evidencia real archivada R2. Un ejecutor falso recorrió el plan y provocó fallo en cada paso para comprobar que ningún callback posterior se invocara. Esto valida los casos host, no toda la semántica de Android ni elimina carreras.

El recolector se probó con directorios reales **del host**, no en la shell de Moto B: su compatibilidad con Toybox, `run-as` y el comportamiento de stdin permanece pendiente. Si falla o devuelve salida no reconocida en una ejecución posterior, el coordinador debe detenerse; no se debe tratar como inventario vacío.

## Fase B observada

Se ejecutó una sola vez el adaptador de lectura mediante `python3 -B experiments/e2d1/tools/run_r4_readonly.py --evidence experiments/e2d1/evidencias/e2d1a-r41-ejecucion-20261201`. El primer paso `adb devices -l` terminó exit 0 pero devolvió únicamente `List of devices attached`, sin dispositivos. El parser rechazó correctamente `found 0`; el coordinador terminó exit 1 y **no ejecutó ningún paso posterior**: salida ADB y códigos (evidencia o artefacto local no incluido). No se intentó reconexión ni se repitió el comando en esta ejecución.

Por ello no hay evidencia nueva de API, build, usuarios, UID, versiones, hashes instalados, inventarios, informe o procesos. Los valores de R2/R3 y la confirmación del usuario de ausencia de interacción posterior son antecedentes e información proporcionada por el usuario, respectivamente, no observaciones de esta fase B. Tampoco se completó la auditoría local de APK dentro del plan de fase B, porque sus pasos se encontraban después de la lectura ADB que falló.

## Riesgos y próximos requisitos

Cuando el dispositivo vuelva a estar disponible, un nuevo preflight debe repetir todo el plan con una carpeta de evidencia nueva y autorización de lectura vigente. Aun con resultado satisfactorio, el criterio R3 solo sustenta ausencia razonable de trabajo: `running` e `importing` siguen sin lectura directa, los registros son best effort, las consultas no son atómicas, puede existir un worker transitorio y no se inspeccionaron datos privados del usuario adicional. Una eventual actualización requiere autorización separada y control del dispositivo durante la operación.

No se ejecutaron `adb install`, `install -r`, instrumentación, simulación, importación PRN, force-stop, borrado, USB físico o impresión. No se iniciaron ni detuvieron apps, no se modificaron Print Bridge o E2-D1-B y no se realizaron operaciones Git de escritura.

> Las referencias a evidencias operativas señalan archivos locales no versionados; pueden no estar disponibles en otros checkouts.
