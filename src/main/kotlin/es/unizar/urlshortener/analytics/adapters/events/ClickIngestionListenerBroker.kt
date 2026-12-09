package es.unizar.urlshortener.analytics.adapters.events

import es.unizar.urlshortener.analytics.application.UpdateLinkStats
import es.unizar.urlshortener.clicks.ClickLoggedEvent
import es.unizar.urlshortener.clicks.ClickLoggedIngestionEvent
import es.unizar.urlshortener.clicks.application.toClick
import es.unizar.urlshortener.clicks.toClickLoggedEvent
import es.unizar.urlshortener.links.ShortUrlCreatedEvent
import es.unizar.urlshortener.links.ShortUrlDeactivatedEvent
import es.unizar.urlshortener.links.UrlExpirationEvent
import org.springframework.amqp.rabbit.annotation.RabbitListener
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.modulith.events.ApplicationModuleListener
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
