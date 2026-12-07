# Feature: URL Management (Deactivation)

## Decisión

**Owner module**: `links` | **Event-coupled**: Y (`links` publica `ShortUrlDeactivatedEvent` y `analytics` guarda la fecha de baja)

Se permite al creador de una URL corta desactivarla mediante una clave de gestión que se genera al crearla. Una vez desactivada, la URL deja de redirigir y las peticiones devuelven `410 Gone`. La desactivación se conserva en la base de datos y se comunica al módulo `analytics` mediante un evento.

**Traps**: guardar la clave de gestión sin cifrar o sin aplicar un hash supone un riesgo de seguridad; si la desactivación no se propaga a las réplicas que utilizan caché, podrían seguir devolviendo `307`; las peticiones de desactivación concurrentes deben evitar que se publiquen eventos duplicados.

**Technology hints**: `@Transactional` para gestionar las operaciones; `SecureRandom` y SHA-256 para generar y almacenar de forma segura las claves; Spring Data JPA y PostgreSQL para guardar el estado; `@EventListener` para procesar `ShortUrlDeactivatedEvent` en `analytics` durante la transacción de baja.

---

- **Weight:** 13
- **Event-coupled:** Y
- **ADR:** [0004 · Gestión de URLs con desactivación segura y eventos entre módulos](../adr/0004-url-management-deactivation.md)

## Criterios de aceptación

La ejecución de `.\gradlew.bat check` y la comprobación con dos réplicas en Docker Compose terminaron correctamente.

- [x] `POST /api/link` con una URL válida devuelve `201`, incluye `Location` con la URL corta y devuelve `url`, `hash` y una `managementKey` no vacía. La clave se entrega solo al crear el enlace y la respuesta incluye `Cache-Control: no-store`.
- [x] `POST /api/link` con una URL no válida, vacía o formada solo por espacios devuelve `400` y no crea ningún enlace.
- [x] Cada enlace nuevo recibe una clave distinta. En la base de datos se guarda su hash SHA-256.
- [x] Antes de desactivar un enlace, `GET /{hash}` devuelve `307` con `Location` igual a la URL original.
- [x] `DELETE /api/link/{hash}` con la clave correcta en `X-Management-Key` devuelve `204` con el cuerpo vacío.
- [x] Si la clave falta, está vacía, es incorrecta o pertenece a otro enlace, `DELETE /api/link/{hash}` devuelve `403 Problem Detail` y el enlace sigue redirigiendo con `307`.
- [x] `DELETE /api/link/{hash}` para un hash inexistente devuelve `404 Problem Detail`.
- [x] Tras la baja, `GET /{hash}` devuelve `410 Problem Detail` sin redirigir ni publicar un clic.
- [x] Un segundo `DELETE` con la clave correcta devuelve `410 Problem Detail` y no vuelve a publicar `ShortUrlDeactivatedEvent`.
- [x] Los enlaces antiguos que no tienen clave de gestión siguen redirigiendo y su desactivación devuelve `403`.
- [x] Tras una baja correcta, `analytics` recibe `ShortUrlDeactivatedEvent` y guarda la fecha de baja. Una baja rechazada no produce ese cambio.
- [x] Con el enlace en caché, se envía un `DELETE` concurrente a cada réplica con la misma clave. Uno devuelve `204` y el otro `410`. Después, el `GET /{hash}` devuelve `410` a través de Nginx y directamente en las dos réplicas.

## Evidencias de escalabilidad

Con Docker Compose, se creó un enlace mediante Nginx. Se hizo una redirección desde cada réplica y ambas respondieron `307`. Después se enviaron dos solicitudes de baja simultáneas con la misma clave, una a cada réplica. Una devolvió `204` y la otra `410`. Al consultar de nuevo el enlace a través de Nginx y directamente en `app1` y `app2`, las tres peticiones devolvieron `410`.

Para repetir la prueba, generar el JAR con `./gradlew bootJar` y arrancar con `docker compose up -d --build --wait`. Crear un enlace por Nginx, acceder a él desde ambas réplicas y enviar una baja a cada una en paralelo con `docker compose exec -T` y la misma `X-Management-Key`. Comprobar el resultado desde Nginx y desde cada réplica.

## Calidades

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `UrlManagementFlowTests` cubre la creación, el hash de la clave, los rechazos, la publicación de un único evento y la ausencia de clics tras la baja. `LinkStatsConcurrencyTests` comprueba cómo se aplica el evento a las estadísticas |
| **Scalability** | 3.5 | Con Docker Compose y dos réplicas, repetir la prueba de redirección y baja concurrente. Se espera un `204`, un `410` y que las consultas siguientes devuelvan `410` en las dos réplicas y en Nginx |
| **Engineering** | 1.5 | `.\gradlew.bat check` terminó con `BUILD SUCCESSFUL` en Windows. El comando ejecuta las comprobaciones de estilo, análisis estático, pruebas, arquitectura y cobertura. Véase el ADR 0004 |

**Indicative total:** 10 / 10

Este total es la autoevaluación de las comprobaciones anteriores. La baja publica un evento nuevo entre módulos. Su consumidor es síncrono y usa `@EventListener`. El requisito de escalado de nivel 3 descrito en el README indica `@ApplicationModuleListener`.

## Declaración de uso de IA

- **Tools / skills:** ChatGPT
- **Used for:** Se utilizó como apoyo con el consumidor de bajas, las pruebas y la revisión de la documentación.
- **Human-reviewed:** Se revisó el código y se ejecutaron las pruebas automáticas y la comprobación manual con Docker Compose en Windows.

## Course guidance (instructor)

The acceptance criteria include the existing acceptance criteria that do not contradict the proposal.

### Drift (instructor)

Every link created with `POST /api/link` gets a management key, returned once in that response, so you don't need a separate `/api/managed-links` endpoint. A second `DELETE` with the correct key returns **410**, because the link is already gone, not **204**.

### Acceptance criteria (instructor)


#### Success

- [x] `POST /api/link` returns **201**, `Location`, and JSON `url` + `hash`, and also returns `managementKey` once
- [x] The stored row holds a digest of `managementKey` and does not hold the key
- [x] `DELETE /api/link/{hash}` with the correct `X-Management-Key` returns **204** and an empty body

#### Rejection

- [x] A missing or wrong `X-Management-Key` returns **403** Problem Detail, and `GET /{hash}` still returns **307**
- [x] An unknown hash returns **404** Problem Detail
- [x] After **204**, `GET /{hash}` returns **410** Problem Detail and does not publish a click
- [x] A second `DELETE` with the correct key returns **410** Problem Detail

#### Both replicas

- [x] Concurrent deletes with the correct key produce one **204**. The next `GET /{hash}` through the load balancer returns **410**
