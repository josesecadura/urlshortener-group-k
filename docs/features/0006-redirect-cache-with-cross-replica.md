# Feature: Redirect Cache with Cross-Replica Invalidation

## Decisión

**Owner module**: `links` | **Event-coupled**: Y (la invalidación se propaga con `ShortUrlUpdatedEvent`)

Guarda en una caché compartida la correspondencia hash → destino. Cuando una URL se desactiva o se elimina, un `ShortUrlUpdatedEvent` invalida la caché en todas las réplicas.

**Traps**: una caché `@Cacheable` en proceso no se comparte entre réplicas: los clientes podrían recibir destinos obsoletos desde la réplica que no la invalidó. La expiración solo por TTL tampoco satisface el nivel 4.

**Technology hints**: Redis con TTL, bloqueo pesimista al rellenar la caché, `@TransactionalEventListener(AFTER_COMMIT)`, eventos de Spring Modulith y RabbitMQ.

---

- **Weight:** 21

- **Event-coupled:** Y

- **ADR:** [0006-redirect-cache-invalidation](../adr/0006-redirect-cache-invalidation.md)

## Criterios de aceptación

### Éxito

- [X] `GET /{hash}` para un hash desconocido devuelve **404** `ProblemDetail`, y ese `404` no se almacena en caché.
- [X] Si después se crea ese hash, el primer `GET /{hash}` devuelve **307** con `Location` = destino.
- [X] `GET /{hash}` para un hash activo devuelve **307** con `Location` = destino.
- [X] Un `GET /{hash}` posterior para ese hash activo devuelve **307** con el `Location` almacenado en caché.

### Rechazo

- [X] Después de la acción que detiene la redirección, `GET /{hash}` devuelve **410** Problem Detail sin esperar a que venza el TTL de la entrada de caché.
- [X] Mientras el enlace está detenido, `GET /{hash}` devuelve **410** Problem Detail.
- [X] Después de eliminar el enlace, `GET /{hash}` devuelve **404** Problem Detail.

### Ambas réplicas

- [X] El **307** activo y el **410** detenido mantienen la misma respuesta cuando el balanceador envía `GET /{hash}` a cualquier réplica. Una caída del broker no retrasa la detención de una redirección (no queda un **307** obsoleto).


## Evidencias de escalabilidad

- **Redis compartido.** Las 2 réplicas comparten la misma caché Redis. En Compose, `app1` llenó la caché y la desactivación en `app2` dejó ambos GET en `410`. En la prueba de borrado físico, el barrido eliminó la clave antes de que venciera su TTL y las dos réplicas devolvieron `404`. [RedisRedirectCacheTests.kt](../../src/test/kotlin/es/unizar/urlshortener/links/RedisRedirectCacheTests.kt)
- **Concurrencia.** El test controla el orden de las peticiones con PostgreSQL y Redis reales. La desactivación espera mientras una redirección rellena Redis. Al terminar, la clave queda borrada y el GET devuelve `410`. [RedirectCacheConcurrencyPostgresTests.kt](../../src/test/kotlin/es/unizar/urlshortener/links/RedirectCacheConcurrencyPostgresTests.kt)
- **Nivel 4.** `ShortUrlUpdatedEvent` sale de `links`, se consume en `cacheinvalidation` y viaja por RabbitMQ hacia una cola compartida. Los tests comprueban el envío tras el commit, el rollback, los mensajes sin ruta, el borrado en Redis y el reenvío automático tras la caída del broker. [RedirectCacheRabbitmqTests.kt](../../src/test/kotlin/es/unizar/urlshortener/links/RedirectCacheRabbitmqTests.kt) · [RedirectCacheRecoveryTests.kt](../../src/test/kotlin/es/unizar/urlshortener/links/RedirectCacheRecoveryTests.kt)
- **Carga del producto.** `docker compose --profile load run --rm k6` ejecutó 1.404 comprobaciones de creación y redirección con 5 usuarios virtuales durante 30 segundos. Hubo 0 fallos, 46,48 peticiones/s y un p95 de 13,46 ms. [load.k6.js](../../scripts/load.k6.js)

## Calidades

`./gradlew check --rerun-tasks` pasó en local con 55 tests, 0 fallos y 0 omitidos. La CI de esta versión está pendiente. Las puntuaciones de Correctness y Engineering son propuestas para cuando se valide la entrega.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5/5 propuestos | Ejecutar los tests vinculados a los cinco criterios y verificar su resultado en la CI de entrega. |
| **Scalability** | 3,5/3,5 | Reproducir las evidencias de nivel 4 con dos réplicas, Redis compartido, RabbitMQ y recuperación automática. Ejecutar k6 y comprobar que no falla ninguna creación ni redirección. |
| **Engineering** | 1,5/1,5 propuestos | Revisar la declaración de IA y el ADR. Ejecutar `./gradlew check --rerun-tasks` y `ModularityTests`, y comprobar la CI de entrega. |

**Indicative total:** 10 / 10 condicionado a la validación de la CI de entrega.

## Declaración de uso de IA

- **Tools / skills:** Codex y ChatGPT.
- **Used for:** Análisis del código y los requisitos, implementación, diseño y ejecución de pruebas, y revisión de la documentación.
- **Human-reviewed:** He revisado los cambios propuestos, comprobado que cumplieran los requisitos de la feature y discutido las soluciones cuando encontraba algún problema.
