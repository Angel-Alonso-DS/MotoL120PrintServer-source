# Continuidad técnica

Punto de entrada: [estado](ESTADO.md), [validación](VALIDACION.md), [arquitectura](ARQUITECTURA.md) y [experimentos](../experiments/README.md). El objetivo es explorar Gutenprint → Custody → Authority → TransferController para una futura impresora LAN. El cierre simulado B8 y sus fuentes están en validación. La reserva E2-D1 permanece consumida.

Resumen de E2-P4: A, consentimiento humano y autoridad durable, probados con mocks ([resultados](../experiments/e2p4/E2-P4-A-RESULTADOS.md)); B, backend USB Android detrás de esa autoridad ([resultados](../experiments/e2p4/E2-P4-B-RESULTADOS.md)); C, ensayo en Android 7 con 0 bytes del trabajo, PASS ([resultados](../experiments/e2p4/E2-P4-C-RESULTADOS.md)); D, primera impresión física a color, PASS ([resultados](../experiments/e2p4/E2-P4-D-RESULTADOS.md)).

Decisiones: mantener separadas simulación y ruta física; no reanudar automáticamente estados inciertos; permiso USB no sustituye consentimiento; bases distintas no tienen commit conjunto atómico; no confundir bytes aceptados con papel. No repetir B0–B7 ni usar el dispositivo para reparar documentación. Conservar evidencia y firma diagnóstica privadas; no usar dicha identidad para distribución. Véanse [evidencias](EVIDENCIAS.md) y [seguridad](../SECURITY.md).

Siguiente etapa: E5, servidor LAN (decisiones: cliente navegador, imágenes, HTTP con token de emparejamiento, sin aprobación por trabajo para clientes emparejados, `UNCERTAIN` detiene la cola y sesiones con batería), con [E5-A](../experiments/e5a/E5-A-RESULTADOS.md) hecho en host (imagen a PRN) y [E5-B](../experiments/e5b/E5-B-RESULTADOS.md) hecho en host (cola, custodia en archivo y clientes emparejados; compilación Android API24 PASS, sin ejecución en el teléfono); [E5-C1](../experiments/e5c/E5-C1-RESULTADOS.md) hecho (servidor HTTP, emparejamiento y render probados en host, cross-build ARMv7; compilación Android API24 PASS, sin ejecución en el teléfono); [E5-C2](../experiments/e5c/E5-C2-RESULTADOS.md) PASS en dispositivo (app de sesión LAN en ensayo sin envío); [E5-D](../experiments/e5c/E5-D-RESULTADOS.md) PASS en dispositivo (una foto impresa por la LAN); [E5-E](../experiments/e5c/E5-E-RESULTADOS.md) PASS en dispositivo (margen superior de unos 3 mm confirmado en papel); siguen franjas con una imagen de color liso, EXIF 6 en el dispositivo y servicio en primer plano. Toda nueva transmisión física requiere autorización expresa.

Print Bridge (com.goodapps.printbridge) permanece desactivada por decisión del usuario; no reactivarla sin indicación expresa.

Publicación: solo mediante merge squash a `main`, sin subir las ramas de trabajo (`fff863b` contiene la huella de un certificado temporal, retirada en `15d7704`).

Resuelta: experiments/e2p3/authority/test.sh y experiments/e2p3/android/tools/compile.sh contienen también comprobaciones positivas con rg (if ! rg ...) que hacen fallar el script si rg no existe; por tanto, cualquier PASS histórico de esos scripts implica que rg estaba disponible y sus comprobaciones negativas se aplicaron.

## Continuidad del snapshot PUBLICATION-02

Los fixtures R4 incluidos son sintéticos y sus 31 pruebas host pasaron sin ADB. El runner exige configuración y línea base privadas explícitas. E2A se construyó en almacenamiento temporal con firma efímera; no es un release. El desarrollador confirmó la titularidad del código propio y aprobó GPL-3.0-or-later; se mantienen los avisos y términos de terceros. La distribución de APK requiere autorización y revisión separadas. Véase `PUBLICATION-02-RESULTADOS.md` en el paquete de preparación y [avisos de terceros](../THIRD_PARTY_NOTICES.md).
