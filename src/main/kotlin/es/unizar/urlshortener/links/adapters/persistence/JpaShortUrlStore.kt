package es.unizar.urlshortener.links.adapters.persistence

import es.unizar.urlshortener.links.application.ShortUrlStore
import es.unizar.urlshortener.links.domain.ShortUrl
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.Optional

@Component
class JpaShortUrlStore(
    private val repository: JpaShortUrlRepository,
) : ShortUrlStore {
    override fun insert(shortUrl: ShortUrl): ShortUrl = repository.save(shortUrl.toEntity()).toDomain()

    override fun findByHash(hash: String): Optional<ShortUrl> = repository.findById(hash).map { it.toDomain() }

    override fun findByHashForCacheFill(hash: String): Optional<ShortUrl> = repository.findByHashForCacheFill(hash).map { it.toDomain() }

    override fun deactivate(
        hash: String,
        managementKeyHash: String,
        deactivatedAt: Instant,
    ): Int = repository.deactivate(hash, managementKeyHash, deactivatedAt)

    override fun delete(hash: String) = repository.deleteById(hash)

    override fun deleteExpiredURLPeriodic(now: Instant) = repository.deleteExpiredURL(now)

    override fun getExpiredURLPeriodic(now: Instant): List<String> = repository.getExpiredURL(now)

    override fun markExpired(hash: String) = repository.markExpired(hash)
}
