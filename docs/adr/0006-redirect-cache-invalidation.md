# ADR 0006: Caché de redirección invalidada por `ShortUrlUpdatedEvent`

- **Status:** Accepted
- **Date:** 2026-10-23
- **Deciders:** Grupo k / ficha [`0006`](../features/0006-redirect-cache-with-cross-replica.md)


## Contexto

Cada `GET /{hash}` lee el destino de la base de datos. Queremos servir las redirecciones repetidas desde una caché y eliminar la entrada en cuanto la URL deje de ser válida (borrada o caducada), para que ningún cliente reciba un destino obsoleto.

La integración con la caducidad está completada: `redirect()` y `resolve()` usan `noRollbackFor = [UrlExpiredException::class]`, por lo que al detectar una URL caducada conservan el borrado y la publicación de `UrlExpirationEvent` y `ShortUrlUpdatedEvent` antes de devolver `410`. Una petición posterior puede devolver `404` porque el enlace ya no existe. El barrido periódico usa el mismo `now` para seleccionar y borrar URLs caducadas y publica los eventos correspondientes para cada hash.

## Decisión

1. **Redis compartido.** Las dos réplicas leen la misma clave `redirect:{hash}`. El TTL por defecto es de cinco minutos y se reduce si la URL caduca antes. [RedisRedirectCache.kt](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/cache/RedisRedirectCache.kt)
2. **Bloqueo al rellenar la caché.** Si Redis está vacío para ese hash, `LinkService.redirect()` lee la fila con `PESSIMISTIC_WRITE` y mantiene el bloqueo hasta terminar la transacción. Así una desactivación concurrente espera a que termine el rellenado y después puede borrar esa entrada. [LinkService.kt](../../src/main/kotlin/es/unizar/urlshortener/links/application/LinkService.kt) · [JpaShortUrlRepository.kt](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/persistence/JpaShortUrlRepository.kt)
3. **Invalidación tras el commit.** `links` publica su evento público `ShortUrlUpdatedEvent` dentro de la transacción. El listener `AFTER_COMMIT` borra la clave en Redis al confirmar PostgreSQL, aunque RabbitMQ esté caído. [RedirectCacheInvalidator.kt](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/events/RedirectCacheInvalidator.kt)
4. **Envío a RabbitMQ.** El módulo `cacheinvalidation` recibe el evento de `links` después del commit. Envía un mensaje persistente con una confirmación correlacionada por publicación. El envío se completa al recibir un ACK y comprobar que el mensaje no fue devuelto. Un NACK, un mensaje sin ruta o un timeout mantienen la publicación pendiente en el registro JDBC de Spring Modulith. [RedirectCacheEventForwarder.kt](../../src/main/kotlin/es/unizar/urlshortener/cacheinvalidation/adapters/events/RedirectCacheEventForwarder.kt)
5. **Recuperación.** El planificador compartido con ShedLock revisa por defecto cada cinco minutos las publicaciones pendientes de más de 30 segundos. El registro permite recuperar la misma publicación al volver RabbitMQ. Spring Modulith también tiene habilitado el reenvío de pendientes al reiniciar la aplicación. [ScheduledTasks.kt](../../src/main/kotlin/es/unizar/urlshortener/links/scheduling/ScheduledTasks.kt) · [application.yaml](../../src/main/resources/application.yaml)
6. **Una cola para ambas réplicas.** El exchange `links.cache-invalidation` envía con la clave `cache.invalidate` a la cola durable `links.cache-invalidation.queue`. Cualquiera de las dos réplicas puede consumir el mensaje y borrar la clave compartida mediante `InvalidateRedirectCache`. Repetir el borrado es seguro. Compose activa `docker,broker` en ambas réplicas y guarda los datos de RabbitMQ en `rabbitdata`. [Configuración de la cola](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/messageBroker/RedirectCacheBrokerConfiguration.kt) · [Consumidor](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/messageBroker/RedirectCacheBroker.kt) · [docker-compose.yml](../../docker-compose.yml)

## Consecuencias

- Las redirecciones repetidas se sirven desde Redis, pero la desactivación y la caducidad invalidan la entrada después del commit sin esperar a su TTL.
- Redis y RabbitMQ pasan a ser dependencias de la ejecución en Compose. Si RabbitMQ no está disponible, la invalidación local sigue produciéndose y la publicación pendiente se recupera después.
- Deben mantenerse las pruebas de concurrencia, las de recuperación del broker y `ModularityTests` para comprobar que el flujo conserva sus garantías.

## Alternativas consideradas

| Opción | Por qué se descarta |
| --- | --- |
| `@Cacheable` de Spring en proceso | Cada réplica tendría su propia caché, por lo que podrían quedar datos desactualizados. Además, no se usa el evento de invalidación que pide la ficha.|
| Solo expiración por TTL | La caché podría seguir teniendo datos antiguos hasta que expire el tiempo configurado, y eso no cumple lo que pide la ficha. |
| Redis + pub/sub | Reutilizamos RabbitMQ y el registro JDBC que ya usa la 0004 para conservar y reintentar las invalidaciones. |
| Publicar y consumir solo en `links` | El evento de invalidación se quedaría en el mismo módulo de Spring Modulith. |

## Evidencias (defensa)

- [x] Código: [RedisRedirectCache.kt](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/cache/RedisRedirectCache.kt), [LinkService.kt](../../src/main/kotlin/es/unizar/urlshortener/links/application/LinkService.kt), [RedirectCacheInvalidator.kt](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/events/RedirectCacheInvalidator.kt), [RedirectCacheEventForwarder.kt](../../src/main/kotlin/es/unizar/urlshortener/cacheinvalidation/adapters/events/RedirectCacheEventForwarder.kt) y la [configuración de la cola](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/messageBroker/RedirectCacheBrokerConfiguration.kt).
- [x] Pruebas: `RedisRedirectCacheTests` verifica el TTL, Redis compartido y los casos HTTP de error; `RedirectCacheConcurrencyPostgresTests` fuerza el orden entre rellenado y desactivación. `RedirectCacheRabbitmqTests` comprueba el envío tras el commit, el rollback, el consumo real y un mensaje sin ruta. `RedirectCacheRecoveryTests` corta RabbitMQ durante una desactivación y durante un barrido, y comprueba que la misma publicación pasa de `FAILED` a `COMPLETED` y que el consumidor borra de Redis la entrada reintroducida.
- [x] Estructura: `ModularityTests` comprueba los límites de los módulos y genera el diagrama `build/spring-modulith-docs/components.puml`.

```bash
./gradlew test --tests '*RedisRedirectCacheTests' --tests '*RedirectCacheConcurrencyPostgresTests'
./gradlew test --tests '*RedirectCacheRabbitmqTests' --tests '*RedirectCacheRecoveryTests'
./gradlew test --tests '*ModularityTests'
./gradlew check --rerun-tasks
```

### Demostración con dos réplicas

Arranca el producto con `./gradlew bootJar` y `docker compose up --build`. En otra terminal crea una URL, redirige desde `app1` y desactívala desde `app2`.

```bash
enlace=$(curl -fsS -d 'url=https://example.com' http://localhost:8080/api/managed-links)
hash=$(jq -r .hash <<< "$enlace")
clave=$(jq -r .managementKey <<< "$enlace")
docker compose exec -T app1 curl -si "http://localhost:8080/$hash"
docker compose exec -T redis redis-cli EXISTS "redirect:$hash"
docker compose exec -T app2 curl -si -X DELETE -H "Authorization: Bearer $clave" "http://localhost:8080/api/managed-links/$hash"
docker compose exec -T redis redis-cli EXISTS "redirect:$hash"
docker compose exec -T app1 curl -si "http://localhost:8080/$hash"
docker compose exec -T app2 curl -si "http://localhost:8080/$hash"
```

La primera redirección devuelve `307` y Redis pasa de tener la clave a borrarla tras el `204` de la desactivación. Los dos últimos GET devuelven `410`. Para comprobar la carga del producto usa `docker compose --profile load run --rm k6`.
