package es.unizar.urlshortener

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.analytics.adapters.persistence.JpaLinkStatsRepository
import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.ShortUrlDeactivatedEvent
import es.unizar.urlshortener.links.adapters.persistence.JpaShortUrlRepository
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class UrlManagementFlowTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var stats: JpaLinkStatsRepository

    @Autowired
    lateinit var events: ApplicationEvents

    @Autowired
    lateinit var links: JpaShortUrlRepository

    private fun deactivations(hash: String) = events.stream(ShortUrlDeactivatedEvent::class.java).filter { it.hash == hash }.toList()

    @Test
    fun `deactivating a link stops redirects`() {
        val (hash, key) = createManagedLink()

        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isTemporaryRedirect)
            .andExpect(header().string("Location", "https://example.com/managed"))

        mockMvc
            .perform(delete("/api/link/$hash").header("X-Management-Key", key))
            .andExpect(status().isNoContent)
            .andExpect(content().string(""))

        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isGone)
            .andExpect(header().doesNotExist("Location"))
            .andExpect(jsonPath("$.status").value(410))

        // El segundo DELETE encuentra el enlace, pero ya está desactivado.
        mockMvc
            .perform(delete("/api/link/$hash").header("X-Management-Key", key))
            .andExpect(status().isGone)
            .andExpect(content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(410))

        // Se cuentan los avisos de este enlace aunque se haya enviado el DELETE dos veces
        val published = deactivations(hash)
        assertEquals(1, published.size)

        // Solo el GET anterior a la baja puede publicar un clic.
        assertEquals(1L, events.stream(ClickLoggedEvent::class.java).filter { it.hash == hash }.count())
        comprobarEstadisticas(hash, published.single())
    }

    private fun comprobarEstadisticas(
        hash: String,
        event: ShortUrlDeactivatedEvent,
    ) {
        // Se espera a que lleguen tanto el clic anterior como la desactivación
        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            val row = stats.findById(hash).orElse(null)
            assertEquals(1L, row?.totalClicks)
            // La base de datos guarda la fecha con menos precisión que Instant
            val date = row?.deactivatedAt
            assertTrue(date != null && Duration.between(event.deactivatedAt, date).abs() <= Duration.ofMillis(1))
        }
        mockMvc.perform(get("/api/stats/$hash")).andExpect(jsonPath("$.deactivatedAt").doesNotExist())
    }

    @Test
    fun `a wrong key cannot deactivate a link`() {
        val (hash, key) = createManagedLink()

        mockMvc
            .perform(delete("/api/link/$hash").header("X-Management-Key", "wrong-key"))
            .andExpect(status().isForbidden)
            .andExpect(content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(403))

        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isTemporaryRedirect)

        // Se comprueba el rechazo antes de usar la clave correcta
        assertEquals(0, deactivations(hash).size)
        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            val row = stats.findById(hash).orElse(null)
            assertEquals(1L, row?.totalClicks)
            assertNull(row?.deactivatedAt)
        }

        mockMvc
            .perform(delete("/api/link/$hash").header("X-Management-Key", key))
            .andExpect(status().isNoContent)
    }

    @Test
    fun `deactivation requires a key`() {
        val (hash, key) = createManagedLink()

        mockMvc
            .perform(delete("/api/link/$hash"))
            .andExpect(status().isForbidden)

        mockMvc
            .perform(delete("/api/link/$hash").header("X-Management-Key", ""))
            .andExpect(status().isForbidden)

        // Aunque la clave sea correcta, la cabecera antigua no autoriza la baja.
        mockMvc
            .perform(delete("/api/link/$hash").header("Authorization", "Bearer $key"))
            .andExpect(status().isForbidden)

        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isTemporaryRedirect)
    }

    @Test
    fun `unknown link cannot be deactivated`() {
        mockMvc
            .perform(delete("/api/link/nonexistent").header("X-Management-Key", "some-key"))
            .andExpect(status().isNotFound)
            .andExpect(content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.status").value(404))
    }

    @Test
    fun `managed link creation validates urls`() {
        val before = links.count()
        // Se prueban por separado los tres valores que no se pueden acortar
        for (url in listOf("no-es-una-url", "", "   ")) {
            mockMvc
                .perform(post("/api/link").contentType(APPLICATION_FORM_URLENCODED).param("url", url))
                .andExpect(status().isBadRequest)
                .andExpect(content().contentTypeCompatibleWith(APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("about:blank"))
                .andExpect(jsonPath("$.title").value("Bad Request"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("[${url.trim()}] is not a supported URL"))
                .andExpect(jsonPath("$.instance").value("http://localhost/api/link"))
                .andExpect(jsonPath("$.hash").doesNotExist())
                .andExpect(jsonPath("$.managementKey").doesNotExist())
                .andExpect(header().doesNotExist("Location"))
            assertEquals(before, links.count())
        }
    }

    @Test
    fun `each managed link has a different key`() {
        val first = createManagedLink()
        val second = createManagedLink()

        assertNotEquals(first.first, second.first)
        assertNotEquals(first.second, second.second)

        // Se calcula el resumen de cada clave para compararlo con lo que se guardó
        for ((hash, key) in listOf(first, second)) {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            assertEquals(HexFormat.of().formatHex(digest), links.findById(hash).orElseThrow().managementKeyHash)
        }

        // Se intenta desactivar la primera URL con la clave válida de la segunda
        mockMvc
            .perform(delete("/api/link/${first.first}").header("X-Management-Key", second.second))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/${first.first}")).andExpect(status().isTemporaryRedirect)
    }

    @Test
    fun `a link created before management keys stays active`() {
        val (hash, key) = createManagedLink()
        // Las filas creadas antes de este cambio pueden tener la columna de la clave a null.
        val oldLink = links.findById(hash).orElseThrow()
        oldLink.managementKeyHash = null
        links.saveAndFlush(oldLink)

        mockMvc
            .perform(delete("/api/link/$hash").header("X-Management-Key", key))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/$hash")).andExpect(status().isTemporaryRedirect)
    }

    // Se devuelve el hash junto con la clave para que cada prueba use su propio enlace
    private fun createManagedLink(): Pair<String, String> {
        val result =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", "https://example.com/managed"),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.hash").isString)
                .andExpect(jsonPath("$.managementKey").isString)
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn()

        val hash = read<String>(result.response.contentAsString, "$.hash")
        val key = read<String>(result.response.contentAsString, "$.managementKey")
        // La cabecera y el cuerpo deben apuntar al mismo enlace corto
        val shortUrl = read<String>(result.response.contentAsString, "$.url")
        assertEquals("http://localhost/$hash", shortUrl)
        assertEquals(shortUrl, result.response.getHeader("Location"))
        assertTrue(key.isNotBlank())
        return Pair(hash, key)
    }
}
