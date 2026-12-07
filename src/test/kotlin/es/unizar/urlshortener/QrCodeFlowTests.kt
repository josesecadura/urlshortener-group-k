package es.unizar.urlshortener

import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.client.j2se.BufferedImageLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.clicks.ClickLoggedEvent
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.ByteArrayInputStream
import java.time.Duration
import java.time.Instant
import javax.imageio.ImageIO

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class QrCodeFlowTests {
    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var events: ApplicationEvents

    @Test
    fun `pedir un QR devuelve un PNG con la URL corta y no registra clics`() {
        val link = createLink()

        val initial =
            mockMvc
                .perform(get("/api/link/${link.hash}/qr").accept(MediaType.IMAGE_PNG))
                .andExpect(request().asyncStarted())
                .andReturn()

        val result =
            mockMvc
                .perform(asyncDispatch(initial))
                .andExpect(status().isOk)
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE))
                .andReturn()

        val image = ImageIO.read(ByteArrayInputStream(result.response.contentAsByteArray))
        assertNotNull(image)
        val bitmap = BinaryBitmap(HybridBinarizer(BufferedImageLuminanceSource(image)))
        assertEquals(link.location, MultiFormatReader().decode(bitmap).text)
        assertEquals(0, events.stream(ClickLoggedEvent::class.java).filter { it.hash == link.hash }.count())
    }

    @Test
    fun `el QR contiene la URL publica devuelta al crear el enlace`() {
        val link = createLink(forwarded = true)
        assertEquals("http://localhost:8080/${link.hash}", link.location)

        val request = get("/api/link/${link.hash}/qr")
        addForwardedHeaders(request)
        val initial =
            mockMvc
                .perform(request)
                .andExpect(request().asyncStarted())
                .andReturn()

        val result =
            mockMvc
                .perform(asyncDispatch(initial))
                .andExpect(status().isOk)
                .andReturn()

        val image = ImageIO.read(ByteArrayInputStream(result.response.contentAsByteArray))
        val bitmap = BinaryBitmap(HybridBinarizer(BufferedImageLuminanceSource(image)))
        assertEquals(link.location, MultiFormatReader().decode(bitmap).text)
    }

    @Test
    fun `el endpoint QR acepta comodines y ausencia de Accept`() {
        val link = createLink()

        for (accept in listOf(MediaType.valueOf("image/*"), MediaType.ALL, null)) {
            val request = get("/api/link/${link.hash}/qr")
            if (accept != null) {
                request.accept(accept)
            }

            val initial =
                mockMvc
                    .perform(request)
                    .andExpect(request().asyncStarted())
                    .andReturn()

            mockMvc
                .perform(asyncDispatch(initial))
                .andExpect(status().isOk)
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.IMAGE_PNG_VALUE))
        }
    }

    @Test
    fun `una peticion normal siempre redirige a la URL original`() {
        val link = createLink()

        for (accept in listOf<MediaType?>(null, MediaType.IMAGE_PNG, MediaType.valueOf("image/*"), MediaType.ALL, MediaType.TEXT_HTML)) {
            val request = get("/${link.hash}")
            if (accept != null) {
                request.accept(accept)
            }

            mockMvc
                .perform(request)
                .andExpect(status().isTemporaryRedirect)
                .andExpect(header().string(HttpHeaders.LOCATION, "https://example.com/qr"))
        }
    }

    @Test
    fun `pedir el QR de una URL inexistente devuelve 404 sin imagen`() {
        val result =
            mockMvc
                .perform(get("/api/link/unknown-qr/qr").accept(MediaType.IMAGE_PNG))
                .andExpect(status().isNotFound)
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.status").value(404))
                .andReturn()

        assertNotEquals(MediaType.IMAGE_PNG_VALUE, result.response.contentType?.toString())
    }

    @Test
    fun `pedir el QR de una URL desactivada devuelve 410 sin imagen`() {
        val (hash, key) = createManagedLink()
        mockMvc
            .perform(delete("/api/managed-links/$hash").header(HttpHeaders.AUTHORIZATION, "Bearer $key"))
            .andExpect(status().isNoContent)

        val result =
            mockMvc
                .perform(get("/api/link/$hash/qr").accept(MediaType.IMAGE_PNG))
                .andExpect(status().isGone)
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.status").value(410))
                .andReturn()

        assertNotEquals(MediaType.IMAGE_PNG_VALUE, result.response.contentType?.toString())
    }

    @Test
    fun `pedir el QR de una URL caducada devuelve 410 sin imagen`() {
        val expirationTime = Instant.now().plusSeconds(2)
        val link = createLink(expirationTime)

        await().atMost(Duration.ofSeconds(5)).until {
            Instant.now().isAfter(expirationTime)
        }

        val result =
            mockMvc
                .perform(get("/api/link/${link.hash}/qr").accept(MediaType.IMAGE_PNG))
                .andExpect(status().isGone)
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.status").value(410))
                .andReturn()

        assertNotEquals(MediaType.IMAGE_PNG_VALUE, result.response.contentType?.toString())
    }

    @Test
    fun `pedir el QR con un formato incompatible devuelve 406`() {
        val link = createLink()

        mockMvc
            .perform(get("/api/link/${link.hash}/qr").accept(MediaType.TEXT_HTML))
            .andExpect(status().isNotAcceptable)
            .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE))
            .andExpect(jsonPath("$.status").value(406))
    }

    private fun createLink(
        expirationTime: Instant? = null,
        forwarded: Boolean = false,
    ): CreatedLink {
        val request =
            post("/api/link")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("url", "https://example.com/qr")
        if (expirationTime != null) {
            request.param("expirationTime", expirationTime.toString())
        }
        if (forwarded) {
            addForwardedHeaders(request)
        }
        val result =
            mockMvc
                .perform(request)
                .andExpect(status().isCreated)
                .andReturn()
        return CreatedLink(
            hash = read(result.response.contentAsString, "$.hash"),
            location = requireNotNull(result.response.getHeader(HttpHeaders.LOCATION)),
        )
    }

    private fun createManagedLink(): Pair<String, String> {
        val result =
            mockMvc
                .perform(
                    post("/api/managed-links")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("url", "https://example.com/managed-qr"),
                ).andExpect(status().isCreated)
                .andReturn()
        return read<String>(result.response.contentAsString, "$.hash") to
            read<String>(result.response.contentAsString, "$.managementKey")
    }

    private fun addForwardedHeaders(request: MockHttpServletRequestBuilder) {
        request.header(HttpHeaders.HOST, "localhost:8080")
        request.header("X-Forwarded-Host", "localhost:8080")
        request.header("X-Forwarded-Proto", "http")
    }

    private data class CreatedLink(
        val hash: String,
        val location: String,
    )
}
