# Feature: QR Code Generation

## Decision

**Owner module**: `links` | **Event-coupled**: N

Generates a 256 × 256 PNG QR code on demand at `GET /api/link/{hash}/qr`. It encodes the public
short URL returned in `Location` when the link is created.

**Traps**: generating the image synchronously; changing `GET /{hash}`, which must remain the
normal redirect; and treating a QR request as a click.

**Technology hints**: ZXing (core + javase); `@RequestMapping(produces = "image/png")`; `@Async`.

---

- **Weight:** 8

- **Event-coupled:** N

## Later (after the 2 October agreement)

- **ADR:** [0007 · Generación asíncrona de códigos QR](../adr/0007-qr-code-generation.md)

### Criterios de aceptación corregidos por el profesor

#### Success

- [x] `GET /api/link/{hash}/qr` with `Accept: image/png` returns **200** and `Content-Type: image/png`
- [x] `GET /api/link/{hash}/qr` with `Accept: image/*` returns **200** and `Content-Type: image/png`
- [x] `GET /api/link/{hash}/qr` with `Accept: */*` returns **200** and `Content-Type: image/png`
- [x] `GET /api/link/{hash}/qr` with no `Accept` returns **200** and `Content-Type: image/png`
- [x] The image decodes to the absolute short URL in the `Location` header of `POST /api/link`, not the target
- [x] That short URL resolves to **307** with `Location` = target

#### Rejection

- [x] An unknown hash returns **404** Problem Detail and no image
- [x] An `Accept` the endpoint cannot produce returns **406** Problem Detail
- [x] An expired or deactivated hash returns **410** Problem Detail and no image

#### Both replicas

- [x] A QR request that the load balancer sends to either replica returns a PNG of the same short URL

### Scale evidence

La generación se ejecuta con `@Async` y devuelve un `CompletableFuture`, por lo que el hilo MVC
no codifica la imagen. `QrCodeFlowTests` comprueba que la solicitud PNG inicia procesamiento
asíncrono con `request().asyncStarted()`, sus respuestas de error y que no publica clics.

Los PNG se generan bajo demanda y no se almacenan en Redis, PostgreSQL ni en una caché de la aplicación. Cada réplica puede
generar la misma representación de forma independiente. En Compose, tras `./gradlew bootJar` y
`docker compose up --build`, Nginx devolvió `201` con una URL `http://localhost:8080/{hash}`.
El endpoint QR devolvió PNG de 256 × 256 píxeles con los `Accept` admitidos; el PNG decodificó
esa URL pública y `Accept: text/html` devolvió `406 application/problem+json`. `app1` y `app2`
generaron PNG de la misma URL corta. La solicitud QR no añadió navegadores ni plataformas a las
estadísticas.

### Qualities

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `QrCodeFlowTests` cubre el contrato HTTP, decodifica el PNG y verifica la URL pública; `QrCodeServiceTests` verifica el adaptador ZXing. |
| **Scalability** | 3.5 | `@Async` desplaza la codificación y no existe estado de QR por réplica; la evidencia de Compose prueba el producto con dos réplicas. |
| **Engineering** | 1.5 | ADR 0007, `ModularityTests` y `./gradlew check` en verde; declaración de IA incluida. |

**Indicative total:** 10 / 10

### AI disclosure

- **Tools / skills:** OpenAI Codex y ChatGPT.
- **Used for:** Análisis de requisitos, propuesta e implementación de la generación QR, diseño de pruebas y revisión de código y documentación.
- **Human-reviewed:** Se revisaron los cambios, los criterios de aceptación, la selección del handler HTTP y los resultados de Gradle y Docker Compose.
