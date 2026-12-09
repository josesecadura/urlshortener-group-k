package es.unizar.urlshortener.clicks.adapters.messageBroker

import es.unizar.urlshortener.clicks.ClickLoggedIngestionEvent
import es.unizar.urlshortener.clicks.application.RecordClickIngestion
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.context.annotation.Profile
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

@Profile("broker")
@Component
class ClickIngestionBroker(
    private val recordClickIngestion: RecordClickIngestion,
    private var eventsRabbit: RabbitTemplate,
) {
    // se crea un listener de rabbitmq, para que al publicar un mensaje en la cola se lea aqui y ejecute esta accion
    //  (si no se usa broker esto se hace con un listener de eventos)
    @RabbitListener(queues = ["clicks.ingest.queue"])
    fun on(event: ClickLoggedIngestionEvent) {
        // si las 2 replicas intentan publicar un mismo evento a la vez, salta excepcion DataIntegrityViolationException,
        // hay condicion de carrera. Solo se procesa en una de las replicas, pero la otra salta excepcion, hay que tratarla
        try {
            recordClickIngestion.recordIngestion(event)
        } catch (_: DataIntegrityViolationException) {
            // caso de que me lleguen el mismo EventID por las 2 replicas, para que no salte excepcion. Ya se habra procesado en una
        }
    }
}
