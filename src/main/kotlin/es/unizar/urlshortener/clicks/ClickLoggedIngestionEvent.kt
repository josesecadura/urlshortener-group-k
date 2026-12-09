package es.unizar.urlshortener.clicks

import java.time.Instant
import java.util.UUID

data class ClickLoggedIngestionEvent(
    val hash: String,
    val occurredAt: Instant = Instant.now(),
    val eventId: UUID = UUID.randomUUID(),
    // Se admiten también los eventos anteriores, que llegaban sin estos dos campos
    val browser: String = "Unknown",
    val platform: String = "Unknown",
)

fun ClickLoggedIngestionEvent.toClickLoggedEvent() =
    ClickLoggedEvent(hash = hash, occurredAt = occurredAt, eventId = eventId, browser = browser, platform = platform)
