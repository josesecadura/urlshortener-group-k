# ADR 0009: Click asincrono usando broker



- **Status:** Proposed | Accepted | Superseded by ADR-XXXX | Deprecated
- **Date:** YYYY-MM-DD
- **Deciders:** Team … / feature card …

## Context

What problem or force requires a choice? (Load, module boundary, tech constraint, feature card, scale evidence, …)

Al ejecutar GET /{hash} se envia el evento en el que se indica que ha habido un click usando el broker Rabbitmq. Se quiere estar seguro de que el click se procesa correctamente y que analythics lo recibe y procesa

El evento ClickLoggedEvent se publica en el modulo links en el LinksService. No se quiere tener que geestionar si esta activado el perfil de broker desde el Servicio, para que sea lo mas simple posible. Por tanto este servicio simplemente publica el evento y otra clase sera quien se encargue se procesarlo segun corresponda

El broker tiene que ser resistenta a caidas y devolver 307 si la redireccion es valida, sin esperar a que se procese todo el evento, incrementen contadores...



## Decision

What we will do. Be concrete (packages, events, libraries, Compose services, test strategy).

Segun si esta activo o no el perfil de broker, el evento es recibido por la clase `ClickForwarder` si el broker esta activo, o por la clase `ClickRecorder` si el broker no esta activo. Si el perfil del broker no esta activo, el funcionamiento es el estandar de la aplicacion.
Si el broker esta activo ClickForwarder recibe el evento y lo publica en el exchange `clicks.ingest` que publica en 2 colas: `clicks.ingest.queue` `analythics.ingest.queue`. La de clicks sera la que se encargue de añadir el click en la BD del modulo clicks yla de analythics se encarga de incrementar el contador que se utilizara para obtener las estadisticas de cada url
La clase `ClickIngestionBroker` sera la que actue de listener en clicks, donde se ha publicado el mensaje y lo trata, ejecutando la funcion recordIngestion que almacena el click en la BD del modulo clicks
La clase `ClickIngestionListenerBroker` sera la que actue analythics, transformando el evento recibido y ejecutado la funcion del Servicio onClick que se encarga de incrementar el contador de clicks

De esta forma un nuevo click se procesa mas rapido, no hay que esperar a que se registre ni incremente. Si la redireccion es valida se devuelve 307

## Consequences

Positive and negative. What becomes easier/harder? What must stay true in CI (`./gradlew test`, Compose, k6)?
Positivo: Al ejecutar una redireccion no hay que esperar a que se registren los clicks en las BD de clicks y analythics. Al usar broker, se responde 307 y se envia mensaje a traves del exchange del broker. Estos mensajes seran procesados por los modulos correspondientes cuando sea posible, mientras tanto seguiran como pendientes

## Alternatives considered

| Option | Why rejected |
| --- | --- |
| … | … |
| … | … |

## Evidence (defence)

- [ ] Code / PR link
- [ ] Test or command that proves the decision (`./gradlew test`, k6, `docker compose …`)
- [ ] Diagram or Modulith doc snippet (`build/spring-modulith-docs/`) if structure changed
