package es.unizar.urlshortener.analytics.adapters.events

import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.clicks.ClickLoggedIngestionEvent
import es.unizar.urlshortener.clicks.toClickLoggedEvent
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

@Component
@Profile("broker")
class ClickIngestionListenerBroker(
    private val updateLinkStats: UpdateLinkStats,
    private var eventsRabbit: RabbitTemplate,
) {
    @RabbitListener(queues = ["analythics.ingest.queue"])
    fun onClick(event: ClickLoggedIngestionEvent) {
        updateLinkStats.onClick(event.toClickLoggedEvent())
    }
}
