# Feature: Async Click Ingestion via Outbox → Broker

## Decision

**Owner module**: `clicks` | **Event-coupled**: Y

Forwards `ClickLoggedEvent` to an external broker (`--profile broker`). The type lives in `clicks`. `links` already publishes it from `LinkService` on redirect. `@ApplicationModuleListener` and the JDBC Event Publication Registry (bootstrapped in the seed) already run the click write off the redirect thread. This feature externalises that in-process publication. Consumers are idempotent.

**Traps**: the seed publication is in-process — the broker path is a structural change (the Compose broker profile is a RabbitMQ stub, with AMQP still unwired); broker-down must leave the 307 in place; at-least-once delivery needs idempotency on the consumer (`eventId` already exists for the in-process listeners).

**Technology hints**: Spring Modulith `ApplicationEventPublicationRegistry`; RabbitMQ or Kafka with `--profile broker`; `@TransactionalEventListener(AFTER_COMMIT)`.

---

- **Weight:** 21

- **Event-coupled:** Y

## Later (after the 2 October agreement)

- **ADR:** none | docs/adr/NNNN-….md *(by when a choice locks a module, the broker, or a library)*

### Acceptance criteria

- [x] GET /$hash con hash siendo el correspondiente a una url valida responde 307 Temporary Redirect
- [x] GET /$hash publica en broker mensaje ClickLoggedIngestionEvent para que de forma asincrona se registre el evento e incremente el contador de clicks en el exchange clicks.ingest, con el hash y el eventId del click.
- [x] El consumidor es idempotente, por cada click (lleva asociado ID), solo se registra en BD 1 vez, aunque el evento llegue mas veces.
- [x] GET /$hash con hash siendo el correspondiente a una url valida, cuando el broker esta caido, responde 307 Temporary Redirect
- [x] Con el broker caido, el click no se pierde, se almacena en Outbox transaccional, quedando como publicacion pendiente. El scheduler realiza periodicamente reintentos de entrega de estos mensajes
- [x] GET /$hash con hash siendo el correspondiente a una url no existente, responde 404 Not Found y no publica ningun mensaje

### Acceptance criteria (instructor)
#### Success
- [x] Without the broker profile, `GET /{hash}` returns **307** and `GET /api/stats/{hash}` still reports `totalClicks`
- [x] An unknown hash returns **404** `ProblemDetails` and does not increase a count
- [x] `GET /{hash}` returns **307** with `Location` = target without waiting for `totalClicks` to increase
- [x] `GET /{hash}` returns **307** with `Location` = target while the broker is down
- [x] After the broker is back, `GET /api/stats/{hash}` shows `totalClicks` 1 for that redirect, with no manual replay

#### Both replicas
- [x] The same `eventId` leaves `totalClicks` at 1, including when the redirect and the stats read hit different replicas

#### Events
- [x] One redirect increases `totalClicks` by 1. Delivering the same `eventId` twice leaves the count unchanged

### Scale evidence

Para probar la scalabilidad del sistema se utiliza docker compose para levantar todo el sistema y se ejecuta docker compose --profile load run --rm k6 que realiza llamadas concurrentes a los metodos POST /api/link para crear una url y GET /{hash} para redireccion, se realiza utilizando el perfil del broker para los eventos sean enviados y consumidos a traves de Rabbitmq.
Con el broker se han realizado 659 iteraciones en 30 segundos, y se han comprobado 1318 checks, todos han sido correctos. 0 % de peticiones fallidas, mediana 10,8 ms, p95 18,1 ms. No ha habido fallos, por lo que los resultados han sido correctos

Se ha alcanzado el nivel 4 porque se crea un nuevo evento **ClickLoggedIngestionEvent** que es enviado y consumido usando RabbitMq. Para ello se ha creado el correspondiente exchange, binding y cola

Se han realizado tests en **RabbitmqTest** donde se comprueba que los mensajes son recibidos por cada cola segun corresponde y que aunque el broker este caido se ejecutan las redirecciones (devuelve 307), los mensajes quedan pendientes para cuando el broker vuelva a estar disponible, lo que permite que la aplicaccion pueda escalar y no depender de errores en el broker

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | Se ha cumplido con todos los criterios de aceptacion propuestos. Se publica mensaje en broker correctamente y se lee por el modulo de clicks que lleva el conteo. Si el broker no responde se queda pendiente y cuando vuelve a funcionar se envia |
| **Scalability** | 3.5 | Ejecutar script load k sobre docker con broker sin fallos. Se ha probado 100 peticiones a la vez.  |
| **Engineering** | 1.5 | Se utiliza ./gradlew check para ejecutar los tests propuestos y todos se ejecutan correctamente. Modularity tests superados |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** Claude
- **Used for:** Se ha utilizado para entender el funcionamiento y como interatuar con rabbitmq, asi como apoyo para entender la documentacion consultada sobre rabbitmq y como integrarlo en spring
- **Human-reviewed:** Se ha revisado los cambios y solucion de problemas propuestos con lo especificado en la documentacion de spring consultada y se ha comprobado si era correcto. No se ha utilizado para generar codigo. Se ha comprobado el funcionamiento realizando distintos tests que probaban las funcionalidades

