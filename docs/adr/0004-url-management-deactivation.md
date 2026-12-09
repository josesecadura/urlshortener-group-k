# ADR 0004: Gestión de URLs con desactivación segura y eventos entre módulos

- **Status:** Accepted
- **Date:** 2026-10-23
- **Deciders:** Grupo K ([ficha 0008](../features/0008-url-management.md))

## Contexto

Se necesita permitir que el creador de una URL corta pueda desactivarla utilizando una clave de gestión generada durante su creación. Una vez desactivada, la URL debe dejar de redirigir y `GET /{hash}` debe devolver `410 Gone`.

La creación se mantiene en `POST /api/link` y la respuesta incorpora una clave de gestión. Se conservan el contrato de `GET /api/stats/{hash}` y la redirección para enlaces activos. La aplicación utiliza dos réplicas detrás de Nginx que comparten una base de datos PostgreSQL.

La funcionalidad 0008 tiene un peso de 13, por lo que se necesita un nuevo evento de dominio que sea consumido por otro módulo de Spring Modulith. La aplicación ya está organizada en los módulos `links`, `clicks` y `analytics`, utilizando una arquitectura de puertos y adaptadores con jMolecules.

También se debe mantener la compatibilidad con la caducidad de URLs (0009) y la caché de redirecciones (0006), que se desarrollan por separado.

## Decisión

1. **Responsabilidad de los módulos.** El módulo `links` se encarga de crear las URLs administrables, generar y comprobar las claves de gestión, guardar el estado de desactivación y controlar las redirecciones. El módulo `analytics` recibe el evento de desactivación y actualiza su registro de estadísticas. Se mantiene la separación entre módulos sin acceder directamente a los paquetes internos `application`, `domain` o `adapters` de otros módulos.

2. **Endpoints HTTP.** `POST /api/link` devuelve `201 Created`, `Location` y un JSON con `url`, `hash` y `managementKey`. Todos los enlaces nuevos reciben una clave, también si se indica una fecha de caducidad. La clave solo aparece en la respuesta de creación, que incluye `Cache-Control: no-store`.

   `DELETE /api/link/{hash}` recibe la clave en `X-Management-Key`. Devuelve `204 No Content` en la primera baja correcta, `403 Forbidden` si la clave falta o es incorrecta, `404 Not Found` si el enlace no existe y `410 Gone` si el enlace ya estaba desactivado y la clave es correcta. Los errores de baja utilizan `ProblemDetail`.

   `GET /{hash}` devuelve `410 Gone` con `ProblemDetail` para un enlace desactivado. En ese caso no se publica ningún clic. Los enlaces activos mantienen la redirección `307` con la cabecera `Location` correspondiente.

3. **Almacenamiento de la clave de gestión.** Se genera una clave aleatoria de 32 bytes mediante `SecureRandom` y se codifica en Base64 compatible con URLs. En PostgreSQL solo se almacena su hash SHA-256 en el campo `managementKeyHash`, sin guardar la clave original.

   La clave no se incluye en los eventos ni en los registros de la aplicación. Los enlaces antiguos sin clave de gestión siguen redirigiendo mientras estén activos y su desactivación devuelve `403`.

   Se utilizan las herramientas criptográficas de Java, por lo que no hace falta añadir nuevas dependencias.

4. **Desactivación y concurrencia.** En lugar de eliminar físicamente una URL, se guarda la fecha de desactivación en `deactivatedAt`.

   Se utiliza una actualización condicional y atómica en PostgreSQL, comprobando que la clave coincide y que `deactivatedAt IS NULL`. Así, si dos peticiones intentan desactivar la misma URL al mismo tiempo, solo una realiza el cambio de estado y publica el evento.

   Solo la petición que cambia la fila devuelve `204` y publica `ShortUrlDeactivatedEvent` y `ShortUrlUpdatedEvent`. La otra devuelve `410`. PostgreSQL mantiene el estado compartido entre las réplicas y se comprueba la desactivación antes de registrar un nuevo clic.

5. **Evento entre módulos.** Se define `ShortUrlDeactivatedEvent(hash, deactivatedAt)` en el paquete público `es.unizar.urlshortener.links`.

   Cuando se desactiva una URL, `links` publica el evento y `analytics` lo recibe mediante `@ApplicationModuleListener`. Tras confirmarse la baja, `LinkStatsService` actualiza la fecha de desactivación de forma asíncrona y en una transacción propia. Se mantiene el contrato público de `GET /api/stats/{hash}`.

   Se comprueba que el procesamiento sea idempotente y que la fecha se conserve aunque los eventos de creación, clic y desactivación lleguen en distinto orden.

   La fecha de baja se conserva en PostgreSQL. Al confirmarse la transacción, `ShortUrlUpdatedEvent` activa la invalidación de la entrada de Redis compartida por ambas réplicas según el [ADR 0006](0006-redirect-cache-invalidation.md).

6. **Puertos y adaptadores.** `LinkController` es un adaptador primario que invoca `CreateShortUrl` y `DeactivateManagedShortUrl`, ambos marcados con `@PrimaryPort`. `LinkService` implementa estos casos de uso y utiliza `ShortUrlStore` y `RedirectCache`, ambos marcados con `@SecondaryPort`. Sus adaptadores acceden a PostgreSQL y Redis, respectivamente.

   Se amplían las clases `ShortUrl` y `ShortUrlEntity` para incorporar la clave de gestión y la fecha de desactivación, conservando la arquitectura existente y las anotaciones de jMolecules.

## Consecuencias

- **Positivas:** Todos los enlaces se crean por el mismo endpoint. Las claves de gestión se guardan mediante su hash, las bajas repetidas no generan eventos duplicados y las dos réplicas comparten el estado en PostgreSQL.
- **Limitaciones:** Los clientes que necesiten dar de baja un enlace deben guardar la clave recibida al crearlo. `analytics` actualiza la fecha de forma asíncrona en una transacción propia, por lo que puede tardar un breve intervalo en reflejar la baja.
- **Integración:** La baja invalida la caché compartida de la 0006. La creación sigue admitiendo la fecha de caducidad de la 0009.

## Alternativas consideradas

| Option | Why rejected |
| --- | --- |
| Crear un endpoint separado en `/api/managed-links` | Duplicaría la creación de enlaces. POST /api/link ya entrega una clave de gestión para cada enlace nuevo |
| Guardar las claves de gestión en texto plano | Permitiría recuperar las claves si se accede a la base de datos. Se almacena únicamente su hash SHA-256 |
| Eliminar físicamente la URL | Se perdería el estado de desactivación y la URL podría devolver `404` en lugar de `410` |
| Comprobar el estado y actualizarlo en operaciones separadas | Dos peticiones concurrentes podrían desactivar la misma URL y publicar eventos duplicados |
| Acceder directamente a las clases internas de `analytics` desde `links` | Rompería la separación de módulos y la arquitectura hexagonal |
| Enviar la baja de `links` a `analytics` a través de un broker externo | Spring Modulith entrega el evento entre los dos módulos dentro de la aplicación. El broker se usa para la invalidación de la caché según el ADR 0006 |

## Evidencias (defensa)

- [x] **Code / PR link:** [LinkController](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/web/LinkController.kt), [LinkService](../../src/main/kotlin/es/unizar/urlshortener/links/application/LinkService.kt) y [LinkStatsListener](../../src/main/kotlin/es/unizar/urlshortener/analytics/adapters/events/LinkStatsListener.kt).
- [x] **Test or command:** `.\gradlew.bat check` terminó con `BUILD SUCCESSFUL`. Las pruebas de esta decisión se pueden repetir con `./gradlew test --tests '*UrlManagementFlowTests' --tests '*LinkStatsConcurrencyTests' --tests '*RedirectCacheConcurrencyPostgresTests'`.
- [x] **Scale evidence:** Con `docker compose up -d --build --wait`, dos bajas concurrentes devolvieron un `204` y un `410`. La siguiente consulta devolvió `410` por Nginx y en cada réplica. El procedimiento está en la [ficha 0008](../features/0008-url-management.md).
- [x] **Diagram:** Recorrido de la baja y sus dos eventos.

```mermaid
flowchart TD
    Delete["DELETE /api/link/{hash}"] --> Port["DeactivateManagedShortUrl"]
    Port --> Service["LinkService"]
    Service --> Store["ShortUrlStore"]
    Store --> DB[("PostgreSQL")]
    Service --> Deactivated["ShortUrlDeactivatedEvent"]
    Deactivated --> Analytics["Actualizar estadísticas"]
    Service --> Updated["ShortUrlUpdatedEvent"]
    Updated --> Evict["Invalidar caché"]
```
