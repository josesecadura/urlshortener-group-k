package es.unizar.urlshortener

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.rabbitmq.RabbitMQContainer
import java.net.ServerSocket

// Configuracion de RabbitMQ para los tests
@TestConfiguration(proxyBeanMethods = false)
class RabbitMqContainer {
    @Bean
    @ServiceConnection
    fun rabbitmq(): RabbitMQContainer {
        // Buscamos un puerto libre para conectar con RabbitMQ
        val puerto = ServerSocket(0).use { it.localPort }

        return RabbitMQContainer("rabbitmq:3.13-management-alpine").apply {
            // Asociamos el puerto elegido con el puerto 5672 del contenedor
            portBindings = listOf("$puerto:5672")
        }
    }
}
