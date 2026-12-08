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

- [x] `POST /api/link` with `url` and no `expiresAt` returns **201**, `Location`, and JSON `url` + `hash`, and `GET /{hash}` keeps returning **307**
- [x] `POST /api/link` with a future ISO-8601 `expiresAt` returns **201** and JSON `url` + `hash`
- [x] Before `expiresAt`, `GET /{hash}` returns **307** with `Location` = target
- [x] A past, current, or unparseable `expiresAt` returns **400** Problem Detail and stores no hash
- [x] While the row remains, at or after `expiresAt`, `GET /{hash}` returns **410** Problem Detail, publishes no click, and leaves `totalClicks` unchanged
- [x] After that row is deleted, `GET /{hash}` returns **404** `ProblemDetails`
- [x] The **410** is decided from the stored timestamp, so a `GET /{hash}` that the load balancer sends to the other replica is also **410** before any sweep runs


### Scale evidence

Fill this section with the evidence of the scalability of the feature.

### Qualities

Fill **Assessed** with the grade you claim; **How to test** must falsify that number if it failed.

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | Todos los tests propuestos se ejecutan correctamente, y cubren los criterios de aceptacion propuestos. Se establece correctamente fecha de caducidad, que se comprueba al intentar acceder a un documento (no permitiendo acceder y marcando la url si esta caducada), no se permite crear url con fecha de caducidad negativa, y se utiliza el scheduler para eliminar periodicamente url caducadas |
| **Scalability** | 0 | No probado |
| **Engineering** | 1.5 | Se utiliza ./gradlew check para ejecutar los tests propuestos y todos se ejecutan correctamente. Modularity tests superados |

**Indicative total:** 5,75 / 10

### AI disclosure
**No AI assistance** was used for this feature.
