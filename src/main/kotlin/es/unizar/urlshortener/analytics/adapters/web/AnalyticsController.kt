package es.unizar.urlshortener.analytics.adapters.web

import es.unizar.urlshortener.analytics.application.GetClientStats
import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.LinkStats
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.ResponseEntity.ok
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

data class LinkStatsResponse(
    val hash: String,
    val totalClicks: Long,
)

@RestController
class AnalyticsController(
    private val getLinkStats: GetLinkStats,
    private val getClientStats: GetClientStats,
) {
    @GetMapping("/api/stats/{hash}/clients")
    fun clients(
        @PathVariable hash: String,
    ): ResponseEntity<*> {
        // Si el enlace existe se devuelven los dos mapas, incluso cuando están vacíos
        val stats = getClientStats.clientsByHash(hash) ?: return unknownHash(hash)
        return ok(stats)
    }

    @GetMapping("/api/stats/{hash}")
    fun stats(
        @PathVariable hash: String,
    ): ResponseEntity<*> {
        val stats = getLinkStats.findByHash(hash) ?: return unknownHash(hash)
        return ok(stats.toResponse())
    }

    private fun unknownHash(hash: String): ResponseEntity<ProblemDetail> {
        // Las dos consultas explican el 404 sin crear contadores para ese hash.
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "[$hash] is not known")
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem)
    }
}

private fun LinkStats.toResponse() = LinkStatsResponse(hash = hash, totalClicks = totalClicks)
