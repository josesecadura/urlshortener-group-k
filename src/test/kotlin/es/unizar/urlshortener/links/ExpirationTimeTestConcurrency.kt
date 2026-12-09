package es.unizar.urlshortener.links

import com.jayway.jsonpath.JsonPath.read
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ExpirationTimeTestConcurrency {
    @LocalServerPort
    private var port: Int = 0

    fun `creacion 100 url`(
        listTarget: MutableList<String>,
        listHash: MutableList<String>,
        clienthttp: HttpClient,
    ) {
        for (i in 0..100) {
            val url = "https://example.com/${UUID.randomUUID()}"
            val expiration = Instant.now().plus((i + 1).toLong(), ChronoUnit.MINUTES).toString()
            listTarget.addLast(url)
            val body =
                "url=" + URLEncoder.encode(url, Charsets.UTF_8) + "&expirationTime=" +
                    URLEncoder.encode(expiration, Charsets.UTF_8)

            val response =
                clienthttp.send(
                    HttpRequest
                        .newBuilder(URI("http://127.0.0.1:$port/api/link"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                    HttpResponse.BodyHandlers.ofString(),
                )
            Assertions.assertEquals(201, response.statusCode())
            listHash.addLast(read<String>(response.body(), "$.hash"))
        }
    }

    fun `comprobacion 100 redirecciones datos`(
        listTarget: MutableList<String>,
        listHash: MutableList<String>,
        clienthttp: HttpClient,
    ) {
        for (i in 0..100) {
            val hash = listHash[i]
            val response =
                clienthttp.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/$hash")).GET().build(),
                    HttpResponse.BodyHandlers.discarding(),
                )
            Assertions.assertEquals(307, response.statusCode())
            Assertions.assertEquals(
                listTarget[i],
                response
                    .headers()
                    .firstValue("Location")
                    .orElseThrow { AssertionError("Falta la cabecera Location") },
            )
        }
    }

    @Test
    fun `test creacion url y redireccion concurrentes`() {
        // contador sobre el que cada thread hara un await, para que empiecen los 2 a la vez
        val empezar = CountDownLatch(1)
        val clienthttp = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

        val pool = Executors.newFixedThreadPool(2)

        val tasks =
            List(2) {
                pool.submit {
                    empezar.await()
                    var listTarget = mutableListOf<String>()
                    var listHash = mutableListOf<String>()

                    `creacion 100 url`(listTarget, listHash, clienthttp)
                    `comprobacion 100 redirecciones datos`(listTarget, listHash, clienthttp)
                }
            }
        empezar.countDown() // para salir del await
        tasks.forEach { it.get() } // espera a que las 2 terminen
        pool.shutdown()
    }
}
