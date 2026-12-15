package es.unizar.urlshortener.links

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.application.CreateShortUrl
import es.unizar.urlshortener.links.application.ExpiredURL
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class CorreccionExpirationUrlTests {
    @Autowired
    private lateinit var createShortUrl: CreateShortUrl

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var jdbc: JdbcTemplate

    @Autowired
    lateinit var expiredURL: ExpiredURL

    @Autowired
    lateinit var getLinkStats: GetLinkStats

    @Autowired
    lateinit var updateLinkStats: UpdateLinkStats

    @LocalServerPort
    private var port: Int = 0

    fun crearUrl(
        url: String,
        dateExpiration: String,
    ): String {
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", dateExpiration),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.hash").isString)
                .andReturn()
        val hash = read<String>(create.response.contentAsString, "$.hash")

        return hash
    }

    fun crearUrlBadRequest(
        url: String,
        dateExpiration: String,
    ) {
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", dateExpiration),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.hash").doesNotExist())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON)) // comprueba que tenga Problem Details
                .andReturn()
    }

    @Test
    fun `crear con fecha antigua, actual o no parseable devuelve error y no almacena hash`() {
        // creo url con fecha de expiracion hace 1 año
        val url = "https://example.com/${UUID.randomUUID()}"
        crearUrlBadRequest(url, Instant.now().minus(365, ChronoUnit.DAYS).toString())

        val url2 = "https://example.com/${UUID.randomUUID()}"

        // creo con fecha de expiracion actual
        crearUrlBadRequest(url2, Instant.now().toString())

        val url3 = "https://example.com/${UUID.randomUUID()}"

        // creo con fecha de expiracion no parseable
        crearUrlBadRequest(url3, "2026-12-31 13:00")

        // como no devuelve hash, no se ha podido almacenar en la BD. No hay ningun hash sobre el que hacer redireccion
        // se hace sobre el target
        assertEquals(0, rowsForTarget(url))
        assertEquals(0, rowsForTarget(url2))
        assertEquals(0, rowsForTarget(url3))
    }

    @Test
    fun `crear url caduca en diez segundos y comprobar redirect devuelve expirada`() {
        // creo url con fecha de expiracion dentro de 1 año

        val url = "https://example.com/${UUID.randomUUID()}"
        val hash = crearUrl(url, Instant.now().plus(10, ChronoUnit.SECONDS).toString())

        // simulo que ha habido redireccion para actualizar analythics
        val event = ClickLoggedEvent(hash = hash, eventId = UUID.randomUUID())
        updateLinkStats.onClick(event)
        val estadisticas = getLinkStats.findByHash(hash)
        assertEquals(1, estadisticas?.totalClicks)

        Thread.sleep(10 * 1000) // se para la ejecucion 10 segundos para esperar a que caduque
        // se intenta acceder a esa url con el hash devuelto al crearla
        // se comprueba que devuelve gone, porque la url ha expirado
        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isGone)
            .andExpect(header().doesNotExist("Location"))
            .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON)) // comprueba que tenga Problem Details

        // ya se ha marcado como caducada la url, no tiene que haber incrementado en analythics
        val estadisticas2 = getLinkStats.findByHash(hash)
        // no se incrementa el contador de analythics, tampoco se borra todavia. Se borrara cuando se ejecute la tarea del scheduler
        assertEquals(1, estadisticas2?.totalClicks)

        // se ejecuta la tarea del scheduler
        expiredURL.deleteExpiredURL(Instant.now())
        // compruebo que se ha eliminado de la BD al haber caducado
        assertEquals(0, rowsFor(hash))

        // la fila se ha borrado, ahora get tendra que devolver 404
        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isNotFound)
            .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON)) // comprueba que tenga Problem Details
    }

    private fun rowsFor(hash: String): Int =
        jdbc.queryForObject("select count(*) from short_url where hash = ?", Int::class.java, hash) ?: 0

    private fun rowsForTarget(hash: String): Int =
        jdbc.queryForObject("select count(*) from short_url where target = ?", Int::class.java, hash) ?: 0
}
