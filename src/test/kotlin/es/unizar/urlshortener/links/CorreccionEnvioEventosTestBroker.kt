package es.unizar.urlshortener.links

import es.unizar.urlshortener.clicks.ClickLoggedEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

@ActiveProfiles("broker")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CorreccionEnvioEventosTestBroker {
    @Autowired
    lateinit var events: ApplicationEventPublisher

    @Autowired
    lateinit var jdbc: JdbcTemplate

    @Autowired
    lateinit var transaction: TransactionTemplate

    @Test
    fun `comprobar con broker analythics no recibe ClickLoggedEvent`() {
        val evento = ClickLoggedEvent(UUID.randomUUID().toString())
        transaction.executeWithoutResult { events.publishEvent(evento) }
        // serialized-event contiene toda la informacion del evento. Busco los que contengan el eventId
        val resultado =
            jdbc.queryForObject(
                "select count(*) from event_publication where serialized_event like ?",
                Int::class.java,
                "%${evento.eventId}%",
            )
        // usando el broker, ClickLoggedEvent solo tiene que ser consumido por ClickForwarder
        // sin broker, ClickLoggedEvent tiene que ser consumido por ClickForwarder y ClickListener
        assertEquals(1, resultado)
    }
}
