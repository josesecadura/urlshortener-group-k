package es.unizar.urlshortener.links.application

import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.ShortUrlCreatedEvent
import es.unizar.urlshortener.links.ShortUrlDeactivatedEvent
import es.unizar.urlshortener.links.ShortUrlUpdatedEvent
import es.unizar.urlshortener.links.UrlExpirationEvent
import es.unizar.urlshortener.links.domain.ShortUrl
import jakarta.validation.constraints.Future
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class LinkService(
    private val store: ShortUrlStore,
    private val validator: UrlValidator,
    private val codes: ShortCodeSource,
    private val cache: RedirectCache,
    private val events: ApplicationEventPublisher,
) : CreateShortUrl,
    DeactivateManagedShortUrl,
    InvalidateRedirectCache,
    RedirectShortUrl,
    ResolveShortUrl,
    ExpiredURL {
    @Transactional
    override fun create(
        url: String,
        @Future expirationTime: Instant?,
        // se indica con Future para que solo se admita si la fecha es futura, si se introduce una fecha antigua devuelve 400 Bad Request
    ): CreatedShortUrl {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || !validator.isValid(trimmed)) {
            throw InvalidUrlException(trimmed)
        }
        // Devolvemos la clave al usuario, pero solo guardamos su hash en la BD
        val key = ManagementKeys.issue()
        val stored =
            store.insert(
                ShortUrl(
                    hash = codes.next(),
                    target = trimmed,
                    managementKeyHash = key.sha256,
                    expirationTime = expirationTime,
                ),
            )
        events.publishEvent(ShortUrlCreatedEvent(hash = stored.hash, target = stored.target))
        return CreatedShortUrl(
            hash = stored.hash,
            target = stored.target,
            managementKey = key.plaintext,
        )
    }

    @Transactional
    override fun deactivate(
        hash: String,
        managementKey: String,
    ) {
        val existing = store.findByHash(hash).orElseThrow { LinkNotFoundException(hash) }
        val expectedDigest = existing.managementKeyHash
        if (expectedDigest == null || !ManagementKeys.matches(expectedDigest, managementKey)) {
            throw InvalidManagementKeyException()
        }
        // La consulta solo cambia la fila si su fecha de desactivación sigue vacía.
        val deactivatedAt = Instant.now()
        val updated = store.deactivate(hash, expectedDigest, deactivatedAt)
        if (updated == 0) {
            // Otra petición ya la desactivó, aunque las dos hubieran leído la URL activa.
            throw UrlDeactivatedException(hash)
        }

        // Solo la petición que cambió la fila avisa a analytics e invalida la caché.
        events.publishEvent(ShortUrlDeactivatedEvent(hash = hash, deactivatedAt = deactivatedAt))
        events.publishEvent(ShortUrlUpdatedEvent(hash = hash))
    }

    override fun invalidate(hash: String) = cache.evict(hash)

    @Transactional(noRollbackFor = [UrlExpiredException::class])
    override fun redirect(hash: String): Redirection = redirect(hash, ClientInfo())

    @Transactional(noRollbackFor = [UrlExpiredException::class])
    override fun redirect(
        hash: String,
        client: ClientInfo,
    ): Redirection {
        val redirection = resolve(hash)
        events.publishEvent(
            ClickLoggedEvent(
                hash = hash,
                occurredAt = Instant.now(),
                browser = client.browser,
                platform = client.platform,
            ),
        )
        return redirection
    }

    fun comprobacionExpirado(
        expirationTime: Instant?,
        expired: Int?,
        hash: String,
    ): Boolean {
        var throwUrlExpiredException = false
        if (expired != null && expired == 1) {
            // la url ya se ha marcado como expirada, aun no se ha realizado la tarea del scheduler
            throwUrlExpiredException = true
            // throw UrlExpiredException(hash)
        }
        if (expirationTime != null && Instant.now().isAfter(expirationTime)) {
            // si la url ha caducado, se marca como caducada
            store.markExpired(hash)

            // la URL ya no existe: avisa para invalidar la cache
            events.publishEvent(ShortUrlUpdatedEvent(hash = hash))
            throwUrlExpiredException = true
            // throw UrlExpiredException(hash)
        }
        return throwUrlExpiredException
    }

    @Transactional(noRollbackFor = [UrlExpiredException::class])
    override fun resolve(hash: String): Redirection {
        // 1) caché; 2) si falla, BD y se guarda en caché para la próxima
        // Bloqueamos la fila pq otra replica podria desactivar la URL antes de guardarla en Redis
        val shortUrl =
            cache.get(hash)
                ?: store
                    .findByHashForCacheFill(hash)
                    .orElseThrow { LinkNotFoundException(hash) }
                    .also {
                        // Solo guardamos en cache URLs activas y no caducadas
                        if (
                            it.deactivatedAt == null &&
                            (it.expirationTime == null || Instant.now().isBefore(it.expirationTime))
                        ) {
                            cache.put(it)
                        }
                    }
        // Una URL desactivada ya no debe redirigir al destino
        if (shortUrl.deactivatedAt != null) {
            throw UrlDeactivatedException(hash)
        }

        if (comprobacionExpirado(shortUrl.expirationTime, shortUrl.expired, hash)) {
            throw UrlExpiredException(hash)
        }
        return Redirection(target = shortUrl.target)
    }

    @Transactional
    override fun deleteExpiredURL(now: Instant): Int {
        val listDelete = store.getExpiredURLPeriodic(now)
        for (h in listDelete) {
            // se publica el evento para cada URL que ha caducado
            events.publishEvent(UrlExpirationEvent(hash = h, expirationTime = now))
            events.publishEvent(ShortUrlUpdatedEvent(hash = h))
        }
        return store.deleteExpiredURLPeriodic(now)
    }
}
