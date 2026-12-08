package es.unizar.urlshortener.analytics

import com.jayway.jsonpath.JsonPath.read
import es.unizar.urlshortener.RabbitMqContainer
import es.unizar.urlshortener.analytics.application.GetLinkStats
import es.unizar.urlshortener.analytics.application.LinkStatsStore
import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.clicks.application.RecordClickIngestion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertNotNull
import org.junit.jupiter.api.assertNull
import org.springframework.amqp.core.Binding
import org.springframework.amqp.core.BindingBuilder
import org.springframework.amqp.core.Queue
import org.springframework.amqp.core.TopicExchange
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.support.TransactionTemplate
import org.testcontainers.junit.jupiter.Testcontainers
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.http.MediaType.APPLICATION_FORM_URLENCODED

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@TestConfiguration
class RecorsClickIngestionConfigurationTest {
    private var colaNameTest: String = "clicks.ingest.queueTest"
    private var topicExchangeName: String = "clicks.ingest"

    @Bean
    fun queueTest(): Queue {
        return Queue(colaNameTest, true) // durable=true para que si se se reinicia, se mantenga la cola
    }

    @Bean
    fun binding_test(
        queueTest: Queue,
        topicExchangeName: TopicExchange,
    ): Binding = BindingBuilder.bind(queueTest).to(topicExchangeName).with("#")
}

@ActiveProfiles("broker")
@Testcontainers(disabledWithoutDocker = true)
@Import(RabbitMqContainer::class, RecorsClickIngestionConfigurationTest::class)
@AutoConfigureMockMvc
@SpringBootTest
class RecordClickIngestionTestAnalytics {
    @Autowired
    lateinit var recordClickIng: RecordClickIngestion

    @Autowired
    lateinit var jdbc: JdbcTemplate

    @Autowired
    lateinit var mockMvc: MockMvc

    // al iniciarse el sistema, el listener de ClickIngestionBroker tambien se inicia y no puedo tener 2 listeners contra una misma cola
    // creo una nueva cola sobre la que voy a leer los mensajes
    private var colaName: String = "clicks.ingest.queueTest"
    private var topicExchangeName: String = "clicks.ingest"

    @Autowired
    lateinit var rabbit: RabbitTemplate

    @Autowired
    lateinit var getLinkStats: GetLinkStats

    @Autowired
    lateinit var updateLinkStats: UpdateLinkStats



    @Autowired
    lateinit var events: ApplicationEventPublisher

    // para que un evento se publique necesito hacerlo dentro de una transaccion
    @Autowired
    lateinit var transaction: TransactionTemplate

    var timeout = 5000L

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
    fun `a click is logged in jdbc once, consumidor idempotente`() {
        val hash=crearURL()

        val event = ClickLoggedEvent(hash=hash ,eventId = UUID.randomUUID())



        // llamo REDELIVERIES veces a la funcion que actualiza el conteo de los clicks para el modulo de estadisticas. Esto simila que le
        // llegan REDELIVERIES veces el mismo mensaje desde rabbitmq, con el mismo EventID.

        // Aunque llegue el mismo EventId +1 vez, el contador solo se incrementa 1 vez
        // One redirect increases `totalClicks` by 1. Delivering the same `eventId` twice leaves the count unchanged
        repeat(REDELIVERIES) { updateLinkStats.onClick(event) }
        // compruebo que solo se ha añadido una vez, por que para cada evento recibido solo se añade en BD una vez (cada evento tiene
        // eventID distinto, se genera al crear el objeto ed la clase evento aleatoriamente)
        // asi compruebo que el consumidor es idempotente

        assertEquals(1, getLinkStats.findByHash(event.hash)?.totalClicks)
    }

    @Test
    fun `hash desconocido devuelve 404 y no incrementa` () {
        //se crea evento con hash desconocido
        val event2 = ClickLoggedEvent(hash=UUID.randomUUID().toString() ,eventId = UUID.randomUUID())
        //se intenta redireccion sobre un hash no creado, tiene que dar 404
        val red=mockMvc
            .perform(get("/$event2.hash"))
            .andExpect(status().isNotFound)
        // se intenta obtener estadisticas sobre un hash no creado, tiene que dar 404
        val estadisticas2 =
            mockMvc
                .perform(
                    get("/api/stats/{hash}", event2.hash)
                        .contentType(APPLICATION_FORM_URLENCODED)
                ).andExpect(status().isNotFound)    // se comprueba que llega error 404

    }

    @Test
    fun `enviar mismo evento en 2 replicas a la vez, solo 1 incremento`(){
        // se simula enviar una peticion a cada una de las replicas
        // se generan 2 hilos para que se envien las peticiones a la vez, asi cada una ira a una de las replicas
        val hash=crearURL()
        val event = ClickLoggedEvent(hash=hash ,eventId = UUID.randomUUID())

        // contador sobre el que cada thread hara un await, para que empiecen los 2 a la vez
        val empezar = CountDownLatch(1)

        val pool = Executors.newFixedThreadPool(2)

        val tasks = List(2) {
            pool.submit {
                empezar.await()
                try {
                    updateLinkStats.onClick(event)   // la "réplica" N procesa el evento

                } catch (_: DataIntegrityViolationException) {

                }
            }
        }
        empezar.countDown() // para salir del await
        tasks.forEach { it.get() }  //espera a que las 2 terminen
        pool.shutdown()

        // The same `eventId` leaves `totalClicks` at 1, including when the redirect and the stats read hit different replicas
        val estadisticas2 =
            mockMvc
                .perform(
                    get("/api/stats/{hash}", hash)
                        .contentType(APPLICATION_FORM_URLENCODED)
                ).andExpect(status().isOk)    // se comprueba que llega error 404
                .andExpect(jsonPath("$.totalClicks").value(1))


    }


    private companion object {
        const val REDELIVERIES = 8
    }
}
