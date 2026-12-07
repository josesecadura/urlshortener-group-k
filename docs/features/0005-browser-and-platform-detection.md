# Feature: Browser and Platform Detection

## Decisión

**Owner module**: `analytics` | **Event-coupled**: Y (`links` obtiene los datos del cliente y `analytics` consume `ClickLoggedEvent` para actualizar las estadísticas)

Se identifica el navegador y el sistema operativo a partir de la cabecera `User-Agent` de cada redirección. Esta información se envía mediante eventos al módulo `analytics`, donde se guardan los recuentos por navegador y plataforma. Las estadísticas se pueden consultar mediante un endpoint.

**Traps**: guardar el `User-Agent` completo puede afectar a la privacidad; identificar navegadores mediante expresiones regulares propias puede producir errores; calcular las estadísticas recorriendo todos los clics sería poco eficiente cuando aumente su número.

**Technology hints**: `uap-java` para identificar el navegador y el sistema operativo; `ClickLoggedEvent` para transmitir la información; Spring Data JPA y PostgreSQL para guardar los recuentos; `@ApplicationModuleListener` para procesar los eventos en `analytics`.

---

- **Weight:** 8
- **Event-coupled:** Y
- **ADR:** [0005 · Estadísticas por navegador y plataforma](../adr/0005-client-stats.md)

## Criterios de aceptación

- [x] `GET /api/stats/{hash}` conserva `hash` y `totalClicks` para un enlace existente.
- [x] Al redirigir un enlace activo con Chrome en Windows, `GET /{hash}` devuelve `307` con `Location` igual al destino. Después de procesar el clic, `GET /api/stats/{hash}/clients` devuelve `200` y muestra un clic en Chrome y otro en Windows.
- [x] Si después se redirige el mismo enlace con Firefox en Linux, la consulta devuelve un clic en Firefox y otro en Linux y conserva los recuentos de Chrome y Windows.
- [x] Una redirección sin `User-Agent` o con una cabecera que no se reconoce devuelve `307` y suma un clic a `Unknown` tanto para el navegador como para el sistema operativo.
- [x] Al consultar un enlace existente sin clics, se devuelven `200` y los mapas `browsers` y `platforms` vacíos. Los clics antiguos sin familias se incluyen en `Unknown`.
- [x] La consulta de estadísticas o la redirección de un hash inexistente devuelve `404 Problem Detail` y no crea estadísticas ni registra clics para ese identificador.
- [x] Si se vuelve a entregar un `ClickLoggedEvent` con el mismo `eventId`, los recuentos de navegador y plataforma solo aumentan una vez.
- [x] La cabecera `User-Agent` original no aparece en el JSON de estadísticas ni se guarda en la base de datos.

## Evidencias de escalabilidad

Se arrancaron dos procesos del JAR con PostgreSQL 16.9 compartido. Se creó una URL corta y se enviaron 40 peticiones de redirección, alternando las dos instancias y realizando hasta 8 peticiones simultáneas. Todas devolvieron `307` con el destino correcto.

Una vez procesados los eventos, se consultaron las estadísticas desde ambas instancias y se obtuvo el mismo resultado.

| Browser | Windows | Linux | Unknown | Total |
| --- | ---: | ---: | ---: | ---: |
| Chrome | 10 | 10 | 0 | 20 |
| Firefox | 10 | 0 | 0 | 10 |
| Unknown | 0 | 0 | 10 | 10 |
| **Total** | **20** | **10** | **10** | **40** |

Ambas instancias consultaron los mismos recuentos guardados en PostgreSQL.

### Comprobación con Docker Compose

Con Docker Compose, se registró un clic con Chrome en Windows en `app1` y otro con Firefox en Linux en `app2`. Ambas redirecciones devolvieron `307`. Tras esperar a que se procesaran los eventos, `GET /api/stats/{hash}/clients` a través de Nginx devolvió `200` con un clic para cada navegador y cada sistema operativo.

Para repetir la comprobación, generar el JAR con `./gradlew bootJar` y arrancar con `docker compose up -d --build --wait`. Crear un enlace en `POST /api/link`, redirigir desde cada servicio con `docker compose exec -T` y su cabecera `User-Agent`, y consultar por Nginx durante un máximo de 10 intentos hasta obtener los cuatro recuentos esperados.

## Calidades

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `ClientStatsFlowTests` cubre redirecciones, contadores, navegadores desconocidos y hashes inexistentes. `LinkStatsConcurrencyTests` comprueba la reentrega de eventos y la actualización concurrente |
| **Scalability** | 3.5 | Registrar un clic en cada réplica y consultar el mismo enlace por Nginx hasta obtener un clic por navegador y sistema operativo. La comprobación anterior con 40 redirecciones se recoge arriba |
| **Engineering** | 1.5 | `.\gradlew.bat check` terminó con `BUILD SUCCESSFUL` en Windows. El comando ejecuta las comprobaciones de estilo, análisis estático, pruebas, arquitectura y cobertura. Véase el ADR 0005 |

**Indicative total:** 10 / 10

## Declaración de uso de IA

- **Tools / skills:** ChatGPT
- **Used for:** Se utilizó como apoyo con el código, las pruebas y la revisión de la documentación
- **Human-reviewed:** Se revisaron y adaptaron los cambios propuestos, se comprobó el funcionamiento de los endpoints y se ejecutaron las pruebas automáticas y las comprobaciones con dos instancias para verificar los resultados

## Course guidance (instructor)

The acceptance criteria include the existing acceptance criteria that do not contradict the proposal.

### Acceptance criteria (instructor)

#### Success

- [x] `GET /api/stats/{hash}` still returns at least `hash` and `totalClicks`
- [x] An unknown hash on `GET /{hash}` returns **404** `ProblemDetails` and does not change a platform count
- [x] After a Chrome-on-Windows redirect, the read returns **200** and that visit is Chrome +1 and Windows +1
- [x] After a later Firefox-on-Linux redirect of the same hash, the read also shows Firefox +1 and Linux +1, and Chrome and Windows stay at the counts from the first visit
- [x] A missing or unrecognised `User-Agent` still returns **307** and counts as `Unknown` +1 for browser and operating system
- [x] The JSON does not contain the raw `User-Agent`

#### Rejection

- [x] The read for an unknown hash returns **404** Problem Detail and adds no browser or operating-system count

#### Both replicas

- [x] After a bounded poll through the load balancer, the counts match a click recorded on either replica

#### Events

- [x] One successful redirect increases the platform counts once. Delivering the same `eventId` twice does not increase them again
