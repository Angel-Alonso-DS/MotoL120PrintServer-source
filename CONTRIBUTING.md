# Guía de contribución

> **Nota de estado y gobernanza:** `MotoL120PrintServer` se encuentra en **fase de investigación experimental** y **no es un producto listo para distribución ni uso en producción**. Las reglas de flujo de ramas, revisión y Pull Requests descritas aquí son una **propuesta operativa inicial pendiente de aprobación definitiva por el propietario del repositorio**.

## 1. Organización del repositorio y responsabilidades

- [experiments/](experiments/README.md): Etapas experimentales aisladas (diagnósticos, simulaciones, persistencia y prototipos de backend físico). Cada experimento conserva su código, pruebas y reporte técnico.
- [docs/](docs/ARQUITECTURA.md): Documentación técnica consolidada (`ARQUITECTURA.md`, `DESARROLLO.md`, `EVIDENCIAS.md`, `ESTADO.md`, `RESULTADOS.md`, `VALIDACION.md`, `CONTINUIDAD.md`).
- [docs/research/](docs/research/): Informes históricos de investigación y diseño de etapas iniciales.

## 2. Flujo de trabajo propuesto y Git Worktree

### Flujo de ramas y Pull Requests (propuesta)

1. Crear ramas dedicadas por tarea o etapa experimental a partir de la rama de integración acordada, manteniendo separados los cambios funcionales de las actualizaciones documentales.
2. No mezclar en un mismo cambio implementaciones funcionales nuevas con evidencias crudas, binarios generados o ediciones de informes históricos cerrados.
3. Antes de proponer un Pull Request, verificar que no existan archivos excluidos por [.gitignore](.gitignore) ni datos operativos locales en el diff, y documentar el alcance exacto de las pruebas ejecutadas.

### Desarrollo paralelo con Git Worktree

Cuando la implementación funcional y el mantenimiento documental avanzan en paralelo, se recomienda usar **worktrees independientes** (por ejemplo, una rama/directorio para implementación activa y `docs/maintenance` para documentación y mantenimiento):

- Cada línea de trabajo opera exclusivamente dentro de su propio worktree asignado.
- La documentación de estado consolidado debe distinguir explícitamente entre lo verificable en la instantánea del worktree y el trabajo en curso en otra rama aún no sincronizada.
- No asumir que una instantánea versionada incluye cambios locales no confirmados de otro worktree.

## 3. Requisitos para cambios funcionales

- **Aislamiento por etapa:** Cada experimento debe declarar qué fuentes reutiliza de etapas previas (véase [experiments/README.md](experiments/README.md)) y no romper contratos compartidos sin actualizar y verificar sus dependientes.
- **Integridad de reservas y custodia:** Ningún cambio en rutas físicas debe exponer interfaces públicas que permitan eludir la reserva durable previa, la custodia del snapshot o los controles de estado antes de transferir datos.
- **Separación de artefactos integrados y *test-support*:**
  - Mantener estrictamente separados los dobles de prueba (`FakeUsbTransport`, `ProfiledFake`, `JdbcTestDriver`, permisos simulados) y los APKs de diagnóstico aislado respecto de cualquier futuro componente integrado.
  - Los *test-support* y scripts de prueba no deben empaquetarse en variantes físicas ni presentarse como validación de hardware real.
- **Parametrización de entorno:** No introducir rutas absolutas locales (`/home/...`, rutas de store local o IPs privadas) en código fuente o scripts; usar variables de entorno documentadas en [docs/DESARROLLO.md](docs/DESARROLLO.md).

## 4. Pruebas host obligatorias antes de solicitar pruebas físicas

Antes de proponer cualquier instalación o prueba en dispositivo Android o impresora:

1. Ejecutar las suites host aplicables sin dispositivo físico siguiendo [docs/DESARROLLO.md](docs/DESARROLLO.md) (con `TEST_DIR` nuevo y limpio).
2. Si el cambio incluye código Android, compilar contra `android.jar` (stubs del SDK) y revisar estáticamente permisos, manifiesto y ausencia de llamadas físicas en variantes simuladas.
3. Registrar exactamente qué casos pasaron en host, qué se probó contra *stubs* o JDBC y qué aspectos siguen sin demostrarse en Android 7 (API 24) o hardware real.
4. No sumar los totales de pruebas de etapas o entornos distintos como si fueran una única suite equivalente.

## 5. Revisión humana para operaciones sobre hardware

Toda operación que involucre dispositivos físicos exige **revisión humana previa y autorización explícita**:

- Conexión o consultas mediante `adb`.
- Instalación o ejecución de APKs en teléfono físico.
- Acceso a USB OTG, solicitud real de permiso USB o apertura de interfaz de impresora.
- Cualquier envío de flujo PRN hacia la impresora (un envío puede iniciar una impresión inmediata en papel).

## 6. Conservación de evidencias y documentación de resultados

- Seguir obligatoriamente [docs/EVIDENCIAS.md](docs/EVIDENCIAS.md):
  - No subir al repositorio APKs, binarios compilados, logs operativos crudos, keystores, bases de datos SQLite generadas ni capturas de dispositivo.
  - No eliminar ni sobrescribir evidencias históricas originales ni restablecer reservas consumidas (como `E2-D1`) para repetir escenarios.
- Al documentar resultados en informes técnicos:
  - Separar **observaciones directas**, **inferencias** y **elementos pendientes**.
  - Indicar fecha, entorno exacto (host, simulación, stubs o dispositivo), tamaño en bytes y `SHA-256` de artefactos evaluados, y un veredicto explícito (`GO` acotado o `NO-GO`).
  - Sanitizar identificadores locales de máquina, red o paquetes ajenos antes de preparar contenido para publicación.

El trabajo actual usa `dev` y worktrees existentes. Ninguna propuesta de ramas o PR autoriza publicar: revisar también el historial alcanzable, no solo el diff ni `.gitignore`. La evidencia privada y el handoff interno no se incorporan a Git.
