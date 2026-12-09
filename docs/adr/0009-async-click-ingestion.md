# ADR 0009: Click asincrono usando broker



- **Status:** Accepted
- **Date:** 2026-12-07
- **Deciders:** Team k / feature card [ficha 0004 - async click ingestion] (../features/0004-async-click-ingestion.md)

## Context

Al ejecutar GET /{hash} se envia el evento en el que se indica que ha habido un click usando el broker Rabbitmq. Se quiere estar seguro de que el click se procesa correctamente y que analythics lo recibe y procesa

El evento ClickLoggedEvent se publica en el modulo links en el LinksService. No se quiere tener que gestionar si esta activado el perfil de broker desde el Servicio, para que sea lo mas simple posible. Por tanto este servicio simplemente publica el evento y otra clase sera quien se encargue de procesarlo segun corresponda

El broker tiene que ser resistente a caidas y devolver 307 si la redireccion es valida, sin esperar a que se procese todo el evento, incrementen contadores...

## Decision

Segun si esta activo o no el perfil de broker, el evento es recibido por la clase `ClickForwarder` si el broker esta activo, o por la clase `ClickRecorder` si el broker no esta activo. Si el perfil del broker no esta activo, el funcionamiento es el estandar de la aplicacion.
Si el broker esta activo ClickForwarder recibe el evento y lo publica en el exchange `clicks.ingest` que publica en 2 colas: `clicks.ingest.queue` `analythics.ingest.queue`. La de clicks sera la que se encargue de añadir el click en la BD del modulo clicks y la de analythics se encarga de incrementar el contador que se utilizara para obtener las estadisticas de cada url
La clase `ClickIngestionBroker` sera la que actue de listener en clicks, donde se ha publicado el mensaje y lo trata, ejecutando la funcion recordIngestion que almacena el click en la BD del modulo clicks
La clase `ClickIngestionListenerBroker` sera la que actue analythics, transformando el evento recibido y ejecutado la funcion del Servicio onClick que se encarga de incrementar el contador de clicks
En analythics si no se utiliza el broker, los eventos van por ClickListener que utiliza el listener de eventos de tipo ClickLoggedEvent

ClickForwarder es un @ApplicationModuleListener, por lo que Modulith guarda el evento en event_publication dentro de la transaccion del redirect y lo marca como completado si se trata correctamente (sin producir excepcion). Si el broker esta caido, queda pendiente y se reenvia (tarea del scheduler). Como el evento tiene EventID no se tratan +1 vez los eventos que llegan duplicados (idempotencia)

De esta forma un nuevo click se procesa mas rapido, no hay que esperar a que se registre ni incremente. Si la redireccion es valida se devuelve 307

## Consequences

Positivo: Al ejecutar una redireccion no hay que esperar a que se registren los clicks en las BD de clicks y analythics. Al usar broker, se responde 307 y se envia mensaje a traves del exchange del broker. Estos mensajes seran procesados por los modulos correspondientes cuando sea posible, mientras tanto seguiran como pendientes

Negativo: Como añadir el click se deja pendiente de ejecutar, las estadisticas pueden ir con retraso

## Alternatives considered

| Option | Why rejected |
| Utilizar solo el broker dentro del modulo de clicks | No supone mejora, ademas el requisito es que los eventos de generen en un modulo y se consuman en otro |
| Seguir utilizando eventos, sin rabbitmq | No cumple el nivel 4 |


## Evidence (defence)

- [x] **Code / PR link:** ClickListener src\main\kotlin\es\unizar\urlshortener\analytics\adapters\events\ClickListener.kt, ClickIngestionListenerBroker src\main\kotlin\es\unizar\urlshortener\analytics\adapters\events\ClickIngestionListenerBroker.kt, ClickForwarder src\main\kotlin\es\unizar\urlshortener\clicks\adapters\events\ClickForwarder.kt,
ClickIngestionBroker src\main\kotlin\es\unizar\urlshortener\clicks\adapters\messageBroker\ClickIngestionBroker.kt,
BrokerConfiguration src\main\kotlin\es\unizar\urlshortener\clicks\adapters\messageBroker\BrokerConfiguration.kt

- [x] **Test or command:**  `./gradlew test` se ejecuto correctamente y termino con Build Successful. Se ha probado manualmente a hacer redireccion y comprobar si llega el evento (si incrementa contador en GET api/stats/{hash})
- [x]**Scale evidence:**  Se ejecuto load k6 para generar multiples creaciones y redirecciones de url y se ejecutaron todas correctamente sin fallos
