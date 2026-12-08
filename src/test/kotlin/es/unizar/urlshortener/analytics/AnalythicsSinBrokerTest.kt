package es.unizar.urlshortener.analytics

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import com.jayway.jsonpath.JsonPath.read

import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED
import org.awaitility.Awaitility
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration


@AutoConfigureMockMvc
@SpringBootTest
class AnalythicsSinBrokerTest {
    @Autowired
    lateinit var mockMvc: MockMvc

    fun crearURL():String {
        val url = "https://example.com/${UUID.randomUUID()}"

        val create =
            mockMvc
                .perform(
                    post("/api/link")
                        .contentType(APPLICATION_FORM_URLENCODED)
                        .param("url", url)
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.hash").isString)
                .andReturn()


        val hash = read<String>(create.response.contentAsString, "$.hash")

        return hash
    }

    fun redireccion(hash:String) {

        mockMvc
            .perform(get("/$hash"))
            .andExpect(status().isTemporaryRedirect)

    }

    @Test
    fun `sin broker get devuelve 307 y apiStats devuelve totalClicks`() {
        val hash=crearURL()
        redireccion(hash)

        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted {
            val estadisticas2 =
            mockMvc
                .perform(
                    get("/api/stats/{hash}", hash)
                        .contentType(APPLICATION_FORM_URLENCODED)
                ).andExpect(status().isOk)    // se comprueba que llega error 404
                //.andExpect(jsonPath("$.totalClicks").value(1))
                .andReturn()
                val clicks = read<Int>(estadisticas2.response.contentAsString, "$.totalClicks")

            assertEquals(1, clicks)
        }




    }
}
