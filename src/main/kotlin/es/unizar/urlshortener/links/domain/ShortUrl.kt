package es.unizar.urlshortener.links.domain

import java.time.Instant

data class ShortUrl(
    val hash: String,
    val target: String,
    val createdAt: Instant = Instant.now(),
    var expirationTime: Instant? = null,
    val managementKeyHash: String? = null,
    val deactivatedAt: Instant? = null,
    var expired: Int? = 0,
    // 1=expirada, 0=valida
)
