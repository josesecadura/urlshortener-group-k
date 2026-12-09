# Feature: URL Expiration

## Decision

**Owner module**: `links` | **Event-coupled**: N (self-contained in links; event coupling only needed at Level 3+ when another module must react to expiry)

Users optionally set an expiration date/time at creation. Accesses after expiry return 410 Gone via Problem Detail. Background sweep deletes or deactivates expired rows.

**Traps**: the sweep runs N times on N replicas with a naive `@Scheduled` — requires a DB-level lock (ShedLock) or leader election to ensure single execution. Claiming Level 3 (weight 13) requires a new event of your own. Adding `expiresAt` to `ShortUrlCreatedEvent` reuses the seed event and does not count.

**Technology hints**: `@Scheduled` + ShedLock; `@Future` Bean Validation; soft-delete pattern.

---

- **Weight:** 13

- **Event-coupled:** N

## Later (after the 2 October agreement)

- **ADR:** none | docs/adr/NNNN-….md *(by when a choice locks a module, the broker, or a library)*

### Acceptance criteria

- [x] POST /api/link con una fecha de caducidad antigua responde 400 (BadRequest error)
- [x] POST /api/link con una fecha de caducidad posterior a la fecha actual responde 201, incluye la cabecera Location y el JSON contiene hash.
- [x] GET /$hash con hash siendo el correspondiente a una url caducada (que todavia no se ha eliminado de la BD por el scheduler) responde 410 Gone y no existe cabecera Location
- [x] GET /$hash con hash siendo el correspondiente a una url valida (no caducada)responde 307 Temporary Redirect
- [x] GET /$hash con hash siendo el correspondiente a una url inexistente devuelve 404 Not Found
- [x] GET /api/stats/$hash con hash siendo el correspondiente a una url valida (no caducada) devuelve 200 OK con LinkStatsResponse(hash, totalClicks)
- [x] GET /api/stats/$hash con hash siendo el correspondiente a una url inexistente devuelve 404 Not Found

### Acceptance criteria (instructor)

#### Success
- [x] `POST /api/link` with `url` and no `expiresAt` returns **201**, `Location`, and JSON `url` + `hash`, and `GET /{hash}` keeps returning **307**
- [x] `POST /api/link` with a future ISO-8601 `expiresAt` returns **201** and JSON `url` + `hash`
- [x] Before `expiresAt`, `GET /{hash}` returns **307** with `Location` = target

#### Rejection
- [x] A past, current, or unparseable `expiresAt` returns **400** Problem Detail and stores no hash
- [x] While the row remains, at or after `expiresAt`, `GET /{hash}` returns **410** Problem Detail, publishes no click, and leaves `totalClicks` unchanged
- [x] After that row is deleted, `GET /{hash}` returns **404** `ProblemDetails`

#### Both replicas
- [x] The **410** is decided from the stored timestamp, so a `GET /{hash}` that the load balancer sends to the other replica is also **410** before any sweep runs


### Scale evidence

Se ha arrancado docker compose con todo el sistema (2 replicas de app, broker rabbitmq y BD) y se ha ejecutado docker compose --profile load run --rm k6 que realiza llamadas concurrentes a los metodos POST /api/link para crear una url y GET /{hash} para redireccion.
Se ha probado a ejecutar usando el perfil de broker y sin el y los resultados en ambos casos han sido los correctos y esperados. Con el broker se han realizado 659 iteraciones en 30 segundos, y se han comprobado 1318 checks, todos han sido correctos. 0 % de peticiones fallidas, mediana 10,8 ms, p95 18,1 ms.
Sin el perfil del broker: se han realizado 683 iteraciones en 30 segundos, se han comprobado 1366 checks y todos han sido correctos. 0 % de peticiones fallidas, mediana 9,0 ms, p95 14,4 ms.
Ambas configuraciones pasan sin fallos y con latencia similar (del mismo orden)

Se ha creado el test ExpirationTimeTestConcurrency.kt donde se crean urls con fecha de expiracion de forma concurrente usando 2 threads.Despues se comprueba usando redirecciones que todas las url se han creado correctamente y son accesibles. Este test demuestra que con 2 hilos todas las url con caducidad se crean y son accesibles

Se ha alcanzado el nivel 3. Cuando el scheduler elimina una URL caducada de la BD se envia el evento **UrlExpirationEvent** que es consumido por el modulo analythcs para eliminar tambien la entrada de su BD. Se publica y consume en modulos distintos

Se ha utilizado el navegador para probar varias redirecciones y obtencion de datos de /api/stats y los resultados son los esperados



### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | Todos los tests propuestos se ejecutan correctamente, y cubren los criterios de aceptacion propuestos. Se establece correctamente fecha de caducidad, que se comprueba al intentar acceder a un documento (no permitiendo acceder y marcando la url si esta caducada), no se permite crear url con fecha de caducidad negativa, y se utiliza el scheduler para eliminar periodicamente url caducadas |
| **Scalability** | 3.5 | Ejecutar script load k sobre docker (con broker y sin broker) sin fallos. Ejecutar test de creacion de url y redirecciones concurrentes con fecha de expiracion y comprobar resultados correctos. |
| **Engineering** | 1.5 | Se utiliza ./gradlew check para ejecutar los tests propuestos y todos se ejecutan correctamente. Modularity tests superados |

**Indicative total:** 10 / 10

### AI disclosure
**No AI assistance** was used for this feature.
