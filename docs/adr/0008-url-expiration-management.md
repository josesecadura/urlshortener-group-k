# ADR 0008: Gestion de expiracion de url y eventos sobre modulos


- **Status:** Accepted
- **Date:** 2026-11-15
- **Deciders:** Team k / feature card [ficha 0009 - URL expiration] (../features/0009-url-expiration.md)

## Context

Al crear una url, el usuario puede establecer una fecha de caducidad en la que si se realiza uan redireccion con fecha actual posterior a la fecha de expracion, se tiene que devolver un error (no se ejecuta la redireccion ni codigo 307).

La creacion se mantiene en `POST /api/link`. Se conserva el contrato de `GET /api/stats/{hash}` y la redirección para enlaces activos. La aplicación utiliza dos réplicas detrás de Nginx que comparten una base de datos PostgreSQL.

Esta funcionalidad tiene un peso de 13, por lo que se crea un nuevo evento que sera generado en links y consumido en analythics. Este evento tiene como funcion informar de que una url ha caducado y que sus datos tienen que ser eliminados de la BD de analythics. Se utiliza la arquitectura de puertos y adaptadores que se sigue en el proyecto

Se debe mantener la compatibilidad con la expiracion de URL y cache de redirecciones

Se van a ejecutar 2 replicas del sistema, por lo que el borrado de url expiradas tiene que realizarse de forma periodica en ambas, no en cada una


## Decision


Cuando el modulo links esta ejecutando una redireccion comprueba si el flag de expiracion esta marcado (url estaria caducada) o si la fecha de expiracion es anterior a la fecha actual, en este ultimo caso llamaria a funcion correspondiente de ShortUrlStore para que marque en la BD esa url como expirada. Asi se devuelve error 410 Gone

Ademas, se ejecuta el scheduler que cada 5 minutos comprueba las url expiradas que hay en la BD y las elimina. En este caso si que envia evento al modulo de analythics para que elimine la informacion que tiene de estas URLs en su BD. Se utiliza Shedlock para garantizar que al tener 2 replicas el barrido que elimina las url expiradas y publica evento se ejecuta solo 1 vez en una de las 2 replicas

Por tanto, segun lo decrito se realizan 2 fases, la primera en la que se marca la url como expirada y la segunda en la que se borra de la BD

Para asegurarse de que la fecha introducida es valida se utiliza @Future y el tipo de dato Instant, lo que asegura que la fecha es parseable y comparable

## Consequences

No es necesario almacenar urls expiradas en la bd para siempre, ya que no se va a poder acceder a ellas y ocuparian espacio innecesario. Por eso se almacenan durante un tiempo hasta que se ejecute la tarea del scheduler


## Alternatives considered

| Option | Why rejected |
| --- | --- |
| Eliminar directamente de la BD al redireccionar | La url devolveria a partir del segundo redirect sobre el mismo hash erro 404 en vez de 410. No se podria acceder a las estadisticas, al ejecutar la primera redireccion se borrarian |
| No eliminar nunca, comprobar siempre si estan caducadas | Si muchas url expiran, estariamos almacenando de forma innecesaria URL a las que no se va a poder acceder |


## Evidence (defence)

- [ ] **Code / PR link:** [LinkService](..\..\src\main\kotlin\es\unizar\urlshortener\links\application\LinkService.kt) [ScheduledTasks](..\..\src\main\kotlin\es\unizar\urlshortener\links\scheduling\ScheduledTasks.kt)
- [ ] **Test or command:**  `./gradlew test` se ejecuto correctamente y termino con Build Successful. El test `ExpirationUrlTests` cubre las pruebas realizadas relacionadas con la expiracion de url
- [ ]**Scale evidence:**  Se ejecuto load k6 para geenrar multiples creaciones y redirecciones de url y se ejecutaron todas correctamente sin fallos. Ademas se ha creado el test `ExpirationTimeTestConcurrency` que añade fecha de expiracion a url creadas concurrentemente
