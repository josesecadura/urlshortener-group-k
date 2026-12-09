# Feature cards (agreement)

Seed cards `0001`–`0003` are provided and ignored in the agreement. Teams add **grown** cards from `0004-…` upward.

## How to create a card (October 2)

1. Pick a feature from the [Feature Catalogue](https://moodle.unizar.es/add/mod/resource/view.php?id=12167300), or write a new catalogue entry in the same shape.
2. Copy [`0000-TEMPLATE.md`](0000-TEMPLATE.md) → `NNNN-short-title.md`.
3. Paste the catalogue entry into `## Decision` and choose a **weight** (5, 8, 13, or 21).
4. Leave `## Later` empty — fill it before the feature is graded.
5. Link the card in [`AGREEMENT.md`](../../AGREEMENT.md).

Personal names and ownership belong in your local `TEAM.md` (git-ignored), not in the card.

## Rules (locked)

- Weight ∈ {**5, 8, 13, 21**} (Fibonacci = ExpectedLevel 1–4)
- **Σ weights = 84** (spend the full budget)
- **≥ 4** grown features (one per member of a team of 4); **≥ 2** event-coupled
- One card per file: `NNNN-short-title.md`
- Owner module must match `AGENTS.md` (or a new module + ADR)
- ADR only when the feature **locks** a decision — see [`../adr/README.md`](../adr/README.md)
- **AI disclosure** and **`./gradlew check` green** are required before grading (not for the agreement)

## Seed (provided, not in agreement)

| ID | Feature | Owner | Event-coupled | Tests |
| --- | --- | --- | --- | --- |
| [0001](0001-create-short-url.md) | Create short URL | `links` | `ShortUrlCreatedEvent` | `POST /api/link`, `LinkFlowTests`, `CreateShortUrlConcurrency(Postgres)Tests` |
| [0002](0002-redirect-and-click-log.md) | Redirect and click log | `links` + `clicks` | `ClickLoggedEvent` | `GET /{hash}`, `LinkFlowTests`, `RecordClickIdempotency(Postgres)Tests` |
| [0003](0003-link-stats.md) | Link stats | `analytics` | `ShortUrlCreatedEvent`, `ClickLoggedEvent` | `GET /api/stats/{hash}`, `LinkFlowTests`, `LinkStatsConcurrency(Postgres)Tests`, `ProcessedClickEventPrune(Postgres)Tests` |

## Grown (index)

| ID | Feature | Owner module | Weight | Event-coupled | ADR |
| --- | --- | --- | --- | --- | --- |
| [0004](0004-async-click-ingestion.md) | Async Click Ingestion via Outbox → Broker | `clicks` | 21 | Y | [0009](../adr/0009-async-click-ingestion.md) |
| [0005](0005-browser-and-platform-detection.md) | Browser and Platform Detection | `analytics` | 8 | Y | [0005](../adr/0005-client-stats.md) |
| [0006](0006-redirect-cache-with-cross-replica.md) | Redirect Cache with Cross-Replica Invalidation | `links` | 21 | Y | [0006](../adr/0006-redirect-cache-invalidation.md) |
| [0007](0007-qr-code-generator.md) | QR Code Generation | `links` | 8 | N | [0007](../adr/0007-qr-code-generation.md) |
| [0008](0008-url-management.md) | URL Management (Deactivation) | `links` | 13 | Y | [0004](../adr/0004-url-management-deactivation.md) |
| [0009](0009-url-expiration.md) | URL Expiration | `links` | 13 | Y | [0008](../adr/0008-url-expiration-management.md) |

**Budget used:** 84 / 84 · **Grown:** 6 / ≥4 · **Event-coupled:** 5 / ≥2
