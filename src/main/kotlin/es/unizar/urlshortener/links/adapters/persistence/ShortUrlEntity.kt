package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.domain.ShortUrl
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "short_url")
class ShortUrlEntity(
    @Id
    var hash: String,
    var target: String,
    var createdAt: Instant = Instant.now(),
    var expirationTime: Instant? = null, // almacena el instante de caducidad si existe, si no caduca -> null
    // Guardamos el hash de la clave y la fecha de desactivacion, sin borrar la URL
    var managementKeyHash: String? = null,
    var deactivatedAt: Instant? = null,
    var expired: Int? = 0,
    // 1=expirada, 0=valida
)

fun ShortUrl.toEntity() =
    ShortUrlEntity(
        hash = hash,
        target = target,
        createdAt = createdAt,
        expirationTime = expirationTime,
        managementKeyHash = managementKeyHash,
        deactivatedAt = deactivatedAt,
    )

fun ShortUrlEntity.toDomain() =
    ShortUrl(
        hash = hash,
        target = target,
        createdAt = createdAt,
        expirationTime = expirationTime,
        managementKeyHash = managementKeyHash,
        deactivatedAt = deactivatedAt,
    )
