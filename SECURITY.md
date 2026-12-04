# Política de seguridad

> **Advertencia de estado:** `MotoL120PrintServer` es un **proyecto de investigación experimental**. No existe un servidor de impresión integrado ni un artefacto apto para producción o distribución pública. Las pruebas físicas actuales tienen alcance diagnóstico acotado o estado `NO-GO` según corresponda en [docs/ESTADO.md](docs/ESTADO.md).

## 1. Superficie de riesgo y alcance experimental

El proyecto interactúa (en sus variantes físicas o diagnósticas) con tres superficies sensibles:

- **USB Host (`android.hardware.usb`):** Selección de dispositivos, permisos temporales de usuario y transferencia *bulk* hacia hardware físico.
- **ADB (`Android Debug Bridge`):** Diagnóstico de solo lectura, instalación de APKs de prueba y lectura de directorios privados de aplicaciones depurables (`run-as`).
- **Almacenamiento y persistencia local:** Importación de archivos PRN mediante SAF, snapshots privados y registro durable de reservas/autorizaciones.

## 2. Riesgos de transferencias físicas e impresiones involuntarias

- **Ejecución física inmediata:** Enviar un flujo PRN ESC/P2 válido por USB puede iniciar una impresión en papel de forma inmediata. La aceptación de bytes por `bulkTransfer` **no confirma impresión completa ni resultado en papel**.
- **Sin garantía *exactly-once*:** El proyecto no demuestra entrega exactamente una vez ante fallos de transporte, desconexiones USB, commits ambiguos o muerte de proceso. Un resultado incierto **no debe reintentarse automáticamente**.
- **Timeouts y bloqueos:** No se ha demostrado un timeout global seguro para todas las llamadas nativas o bloqueantes de transporte físico.
- **Controles obligatorios:**
  - Las variantes de simulación deben excluir completamente el código o capacidad de backend físico en su build.
  - Ninguna sesión física, instalación de APK o comando ADB debe ejecutarse sin revisión humana y autorización explícita previa.

## 3. Protección de autorizaciones y reservas persistentes

- **Frontera previa al transporte:** La arquitectura exige que toda transferencia física pase por una reserva durable síncrona previa (`OneShot` / autoridad SQLite) y validación de integridad del snapshot (`SHA-256` y longitud).
- **Cierre de rutas de bypass:** No deben exponerse constructores, fábricas o métodos públicos de escritura USB física fuera de la frontera controlada por la autoridad de reserva.
- **Integridad de reservas históricas:** Las reservas ya consumidas en dispositivo (por ejemplo `E2-D1`) no deben restablecerse, ni deben desinstalarse paquetes o borrarse datos de aplicaciones para fabricar repeticiones de prueba.

## 4. Separación de interfaces y configuraciones de prueba

- Los APKs diagnósticos actuales son `android:debuggable="true"` (para inspección controlada), usan material de firma local de prueba y en variantes simuladas usan permisos sintéticos y dobles (`FakeUsbTransport`, `ProfiledFake`).
- Estas configuraciones de prueba **no son aptas para distribución**:
  - Una variante destinada a uso real no debe incluir `debuggable=true`, permisos simulados, transportes fake habilitables en producción ni claves de firma efímeras.
  - Los scripts de prueba host (`JdbcTestDriver`, stubs SDK) no validan seguridad, aislamiento de UID ni persistencia real en Android 7.

## 5. Protección de datos operativos y credenciales

Conforme a [docs/EVIDENCIAS.md](docs/EVIDENCIAS.md) y [.gitignore](.gitignore):

- **Nunca versionar en Git:** keystores (`*.keystore`, `*.jks`, `*.p12`, `*.pfx`), claves privadas (`*-key.pem`, `*private*.key`, `/secrets/`), bases de datos generadas en pruebas (`*.db*`, `*.sqlite*`), ni volcados crudos de dispositivos.
- **Sanitizar antes de publicar:** direcciones IP y puertos ADB locales, números de serie de dispositivos, rutas absolutas del usuario (`/home/<usuario>/...`), inventario de paquetes de terceros/UIDs/perfiles multiusuario del teléfono y metadatos de certificados locales de prueba.

## 6. Procedimiento propuesto para reportar vulnerabilidades

> **Nota:** El proyecto aún no ha sido publicado ni dispone de canales privados definitivos de recepción. Antes de abrir el repositorio al público, el propietario deberá definir e incorporar el canal privado de contacto y los plazos de atención.

Cuando el repositorio cuente con un canal privado designado por el propietario:

1. **No divulgar públicamente** detalles explotables, credenciales, direcciones de red local ni evidencias crudas de dispositivos antes de que el reporte sea evaluado.
2. Incluir en el reporte:
   - Etapa o ruta de archivo afectada (`experiments/<etapa>/...`).
   - Descripción del fallo (p. ej. elusión de reserva, fuga de datos operativos, manejo inseguro de descriptores USB o corrupción de estado).
   - Pasos mínimos para reproducir el problema en entorno host o simulado, **sin ejecutar pruebas destructivas ni acciones físicas no autorizadas sobre hardware**.
3. Hasta la definición formal del canal privado, cualquier hallazgo de seguridad detectado durante el desarrollo interno debe comunicarse directamente al propietario del repositorio dentro del flujo privado de revisión.

La credencial de firma anterior apareció en scripts locales y puede estar en la historia. Tratarla como comprometida: mantener la identidad solo para continuidad diagnóstica si se necesita y usar otra identidad para distribución; rotar las credenciales afectadas antes de cualquier uso futuro. El historial requiere revisión antes de enviarse a cualquier remoto.
