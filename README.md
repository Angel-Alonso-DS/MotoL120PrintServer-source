# MotoL120PrintServer

Proyecto experimental para reutilizar un Motorola Moto G4 Plus (Android 7/API 24, ARMv7) como intermediario entre clientes de red y una Epson L120 por USB OTG. Gutenprint 5.3.5 genera PRN ESC/P2; Kotlin/JNI y SQLite se emplean en experimentos independientes. **No existe aún un servidor LAN integrado ni impresión física validada**, tampoco a color.

El último cierre confirmado es [E2-P3.3-B8](experiments/e2p33/E2-P3.3-B8-RESULTADOS.md): validación Android **simulada** B0–B7, con cuatro ejecuciones completadas, rechazo de duplicados y dos muertes reales de proceso antes de abrir el transporte fake. E2-P4-A (consentimiento y autoridad para el backend físico) está [implementado con mocks (35 casos host) y compilado contra API24](experiments/e2p4/E2-P4-A-RESULTADOS.md); sin hardware, sin envío, sin impresión. E2-P4-B encapsula el backend USB Android detrás de esa autoridad, con [PASS host y compilado contra API24](experiments/e2p4/E2-P4-B-RESULTADOS.md). E2-P4-C completó en Android 7 un [ensayo sin envío](experiments/e2p4/E2-P4-C-RESULTADOS.md), sin transferir datos ni imprimir. La aceptación de bytes por un transporte no demuestra una impresión. Véanse el [estado y roadmap](docs/ESTADO.md), la [validación y procedencia](docs/VALIDACION.md) y la [arquitectura](docs/ARQUITECTURA.md).

No hay build global. Empiece por el [índice de experimentos](experiments/README.md) y la [guía de desarrollo](docs/DESARROLLO.md); los comandos host y sus dependencias dependen de la etapa. [Continuidad](docs/CONTINUIDAD.md) resume decisiones y pasos posteriores. Las [evidencias locales](docs/EVIDENCIAS.md) no viajan necesariamente con el repositorio. La distribución de APK no está autorizada; véanse los [avisos de terceros](THIRD_PARTY_NOTICES.md).

## Licencia

El código, la documentación y los fixtures sintéticos propios del proyecto se ofrecen bajo GPL-3.0-or-later; consulte [LICENSE](LICENSE) y los identificadores SPDX. El patrón adaptado de Gutenprint conserva su aviso GPL-2.0-or-later y atribución original. Algunos scripts incorporan fragmentos de terceros; sus avisos y procedencia se detallan en [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
