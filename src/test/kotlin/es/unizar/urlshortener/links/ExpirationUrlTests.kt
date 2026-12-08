package es.unizar.urlshortener.links

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.links.application.CreateShortUrl
import es.unizar.urlshortener.links.application.ExpiredURL
import org.awaitility.Awaitility
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.junit.jupiter.api.assertNull
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class ExpirationUrlTests {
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

    @Test
    fun `crear con fecha antigua, actual o no parseable devuelve error y no almacena hash`() {
        // creo url con fecha de expiracion hace 1 año
        val url = "https://example.com/${UUID.randomUUID()}"

        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().minus(365, ChronoUnit.DAYS).toString()),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.hash").doesNotExist())

        val url2 = "https://example.com/${UUID.randomUUID()}"

        // creo con fecha de expiracion actual
        val create2 =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url2)
                        .param("expirationTime", Instant.now().toString()),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.hash").doesNotExist())

        val url3 = "https://example.com/${UUID.randomUUID()}"

        // creo con fecha de expiracion no parseable
        val create3 =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url3)
                        .param("expirationTime", "2026-12-31 13:00"),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.hash").doesNotExist())
        // como no devuelve hash, no se ha podido almacenar en la BD. No hay ningun hash sobre el que hacer redireccion
        // se hace sobre el target
        assertEquals(0, rowsForTarget(url))
        assertEquals(0, rowsForTarget(url2))
        assertEquals(0, rowsForTarget(url3))
    }

    @Test
    fun `crear url y comprobar redirect funciona`() {
        // creo url con fecha de expiracion dentro de 1 año
        val url = "https://example.com/${UUID.randomUUID()}"

        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().plus(365, ChronoUnit.DAYS).toString()),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.hash").isString)
                .andReturn()

        val hash = read<String>(create.response.contentAsString, "$.hash")
        // se intenta acceder a esa url con el hash devuelto al crearla
        // se comprueba que devuelve redireccion
        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isTemporaryRedirect)
            .andExpect(header().string("Location", url))
    }

    @Test
    fun `crear url caduca en diez segundos y comprobar redirect devuelve expirada`() {
        // creo url con fecha de expiracion dentro de 1 año
        val url = "https://example.com/${UUID.randomUUID()}"

        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().plus(10, ChronoUnit.SECONDS).toString()),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.hash").isString)
                .andReturn()

        val hash = read<String>(create.response.contentAsString, "$.hash")


        //simulo que ha habido redireccion para actualizar analythics
        val event = ClickLoggedEvent(hash=hash ,eventId = UUID.randomUUID())
        updateLinkStats.onClick(event)
        val estadisticas=getLinkStats.findByHash(hash)
        assertEquals(1, estadisticas?.totalClicks)

        Thread.sleep(10 * 1000) // se para la ejecucion 10 segundos para esperar a que caduque
        // se intenta acceder a esa url con el hash devuelto al crearla
        // se comprueba que devuelve gone, porque la url ha expirado
        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isGone)
            .andExpect(header().doesNotExist("Location"))

        //ya se ha marcado como caducada la url, no tiene que haber incrementado en analythics
        val estadisticas2=getLinkStats.findByHash(hash)
        //no se incrementa el contador de analythics, tampoco se borra todavia. Se borrara cuando se ejecute la tarea del scheduler
        assertEquals(1, estadisticas2?.totalClicks)

        // se ejecuta la tarea del scheduler
        expiredURL.deleteExpiredURL(Instant.now())
        // compruebo que se ha eliminado de la BD al haber caducado
        assertEquals(0, rowsFor(hash))

        //la fila se ha borrado, ahora get tendra que devolver 404
        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isNotFound)
    }

    @Test
    fun `scheduled elimina url caducadas`() {
        // creo 2 url que caducan en 10 segundos, espero 10 segundos, ejecuto scheduled tasks y compruebo que se han borrado de BD
        val url = "https://example.com/${UUID.randomUUID()}"
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().plus(10, ChronoUnit.SECONDS).toString()),
                ).andExpect(status().isCreated)
                .andReturn()
        val hash = read<String>(create.response.contentAsString, "$.hash")

        val url2 = "https://example.com/${UUID.randomUUID()}"

        val create2 =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url2)
                        .param("expirationTime", Instant.now().plus(10, ChronoUnit.SECONDS).toString()),
                ).andExpect(status().isCreated)
                .andReturn()
        val hash2 = read<String>(create2.response.contentAsString, "$.hash")

        Thread.sleep(10 * 1000) // se para la ejecucion 10 segundos para esperar a que caduque

        assertEquals(1, rowsFor(hash))
        assertEquals(1, rowsFor(hash2))
        // se podria plantear hacer el test llamando a la task del scheduler, pero la tarea se ejecuta nada mas arrancar y esta puesto
        // que como minimo el Lock permanece activo 1 munuto (lockAtLeastFor), habria que esperar 1 minuto a realizar la llamada

        assertEquals(2, expiredURL.deleteExpiredURL(Instant.now()))
        assertEquals(0, rowsFor(hash))
        assertEquals(0, rowsFor(hash2))
    }

    @Test
    fun `crear url, caduca, comprobar analyhics la ha borrado`() {
        // creo 1 url que caducan en 10 segundos, espero 10 segundos, compruebo si modulo analythics lo ha procesado.
        // Y si al eliminar tambien lo procesa y borra
        val url = "https://example.com/${UUID.randomUUID()}"
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().plus(10, ChronoUnit.SECONDS).toString()),
                ).andExpect(status().isCreated)
                .andReturn()
        val hash = read<String>(create.response.contentAsString, "$.hash")

        val redirect =
            mockMvc
                .perform(
                    get("/$hash"),
                ).andReturn()
        // el procesamiento del evento es asincrono, mockMVC continua en cuanto el controlador responde, no espera a que termine.
        // Por tanto, tengo que esperar un poco hasta que se consuma el evento y se incremente totalClicks
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted {
            val linkStats = getLinkStats.findByHash(hash)
            assertNotNull(linkStats)
            assertEquals(1, linkStats.totalClicks)
        }
        Thread.sleep(11 * 1000) // se para la ejecucion 10 segundos para esperar a que caduque

        // se comprueba que existe la url en la BD y que al ejecutar la tarea de scheduler se borra
        assertEquals(1, rowsFor(hash))
        assertTrue (expiredURL.deleteExpiredURL(Instant.now())>=1)

        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted {
            assertEquals(0, rowsFor(hash))
        }

        // url ha caducado, si intento obtener estadisticas deberia no tener ninguna. Me devuelve null

        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted {
            assertNull(getLinkStats.findByHash(hash))
        }
    }

    @Test
    fun `comprobacion funciona sin expiration time`() {
        // se comprueba que devuelve 201, location y json con url y hash en la respuesta (tipo de dato shortUrlResponse)
        val url = "https://example.com/${UUID.randomUUID()}"
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                ).andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.url").exists())
                .andExpect(jsonPath("$.hash").exists())
                .andReturn()
        val hash = read<String>(create.response.contentAsString, "$.hash")

        // se comprueba que devuelve 307
        val redirect =
            mockMvc
                .perform(
                    get("/$hash"),
                ).andExpect(status().isTemporaryRedirect)
                .andExpect(header().string("Location", url))
                .andReturn()
    }

    @Test
    fun `creacion de url con fecha de expiracion de tipo ISO8601 devuelve 201 y get devuelve la url completa original`() {
        // `POST /api/link` with a future ISO-8601 `expiresAt` returns **201** and JSON `url` + `hash`
        // se comprueba que devuelve 201, location y json con url y hash en la respuesta (tipo de dato shortUrlResponse)
        val url = "https://example.com/${UUID.randomUUID()}"
        // fechas creadas con Instant son del tipo ISO-8601, y es una fecha futura
        val expirationdateISO8601=Instant.now().plus(1, ChronoUnit.HOURS)
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().plus(10, ChronoUnit.SECONDS).toString()),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.url").exists())
                .andExpect(jsonPath("$.hash").exists())
                .andReturn()
        val hash = read<String>(create.response.contentAsString, "$.hash")

        // Before `expiresAt`, `GET /{hash}` returns **307** with `Location` = target
        val redirect =
            mockMvc
                .perform(
                    get("/$hash"),
                ).andExpect(status().isTemporaryRedirect)
                .andExpect(header().string("Location", url))
                .andReturn()
    }

    @Test
    fun `get a las 2 replicas, los 2 devuelven 410`() {
        val url = "https://example.com/${UUID.randomUUID()}"
        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                        .param("expirationTime", Instant.now().plus(5, ChronoUnit.SECONDS).toString()),
                ).andExpect(status().isCreated)
                .andReturn()
        val hash = read<String>(create.response.contentAsString, "$.hash")
        val clienthttp = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
        Thread.sleep(5 * 1000)  // espero a que caduque
        val empezar = CountDownLatch(1)

        val pool = Executors.newFixedThreadPool(2)

        val tasks = List(2) {
            pool.submit {
                // en cada thread voy a lanzar una peticion de redireccion a una url expirada. Al lanzarse las 2 a la vez, cada
                empezar.await()
                val response =
            clienthttp.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/$hash")).GET().build(),
                HttpResponse.BodyHandlers.discarding(),
            )
            assertEquals(410, response.statusCode())


            }
        }
        empezar.countDown() // para salir del await
        tasks.forEach { it.get() }  //espera a que las 2 terminen
        pool.shutdown()
    }



    private fun rowsFor(hash: String): Int =
        jdbc.queryForObject("select count(*) from short_url where hash = ?", Int::class.java, hash) ?: 0

    private fun rowsForTarget(hash: String): Int =
        jdbc.queryForObject("select count(*) from short_url where target = ?", Int::class.java, hash) ?: 0

}
