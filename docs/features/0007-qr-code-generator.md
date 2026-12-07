# Feature: QR Code Generation

## Decisión

**Owner module**: `links` | **Event-coupled**: N

Genera bajo demanda un código QR PNG de 256 × 256 en `GET /api/link/{hash}/qr`. Codifica la URL
corta pública devuelta en `Location` al crear el enlace.

**Traps**: generar la imagen de forma síncrona; cambiar `GET /{hash}`, que debe seguir siendo la
redirección normal; y tratar una petición QR como un clic.

**Technology hints**: ZXing (`core` y `javase`); `@GetMapping(produces = "image/png")`; `@Async`.

---

- **Weight:** 8

- **Event-coupled:** N

- **ADR:** [0007 · Generación asíncrona de códigos QR](../adr/0007-qr-code-generation.md)

## Criterios de aceptación

### Éxito

- [x] `GET /api/link/{hash}/qr` con `Accept: image/png` devuelve **200** y `Content-Type: image/png`.
- [x] `GET /api/link/{hash}/qr` con `Accept: image/*` devuelve **200** y `Content-Type: image/png`.
- [x] `GET /api/link/{hash}/qr` con `Accept: */*` devuelve **200** y `Content-Type: image/png`.
- [x] `GET /api/link/{hash}/qr` sin `Accept` devuelve **200** y `Content-Type: image/png`.
- [x] La imagen se decodifica como la URL corta absoluta de la cabecera `Location` de `POST /api/link`, no como el destino.
- [x] Esa URL corta resuelve con **307** y `Location` = destino.

### Rechazo

- [x] Un hash desconocido devuelve **404** Problem Detail y ninguna imagen.
- [x] Un `Accept` que el endpoint no puede producir devuelve **406** Problem Detail.
- [x] Un hash caducado o desactivado devuelve **410** Problem Detail y ninguna imagen.

### Ambas réplicas

- [x] Una petición QR que el balanceador envía a cualquiera de las réplicas devuelve un PNG de la misma URL corta.

## Evidencias de escalabilidad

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

## Calidades

| Quality | Assessed | How to test |
| --- | --- | --- |
| **Correctness** | 5 | `QrCodeFlowTests` cubre el contrato HTTP, decodifica el PNG y verifica la URL pública; `QrCodeServiceTests` verifica el adaptador ZXing. |
| **Scalability** | 3.5 | `@Async` desplaza la codificación y no existe estado de QR por réplica; la evidencia de Compose prueba el producto con dos réplicas. |
| **Engineering** | 1.5 | ADR 0007, `ModularityTests` y `./gradlew check` en verde; declaración de IA incluida. |

**Indicative total:** 10 / 10

## Declaración de uso de IA

- **Tools / skills:** OpenAI Codex y ChatGPT.
- **Used for:** Análisis de requisitos, propuesta e implementación de la generación QR, diseño de pruebas y revisión de código y documentación.
- **Human-reviewed:** Se revisaron los cambios, los criterios de aceptación, la selección del handler HTTP y los resultados de Gradle y Docker Compose.
