# ADR 0005: Estadísticas por navegador y plataforma

- **Status:** Accepted
- **Date:** 2026-11-21
- **Deciders:** Grupo K ([ficha 0005](../features/0005-browser-and-platform-detection.md))

## Contexto

Se quiere saber cuántos clics recibe un enlace desde cada navegador y sistema operativo. El `User-Agent` también puede incluir la versión, el modelo del dispositivo y otros datos que sobran para hacer ese recuento.

## Decisión

### Detección del cliente

Se analiza la cabecera en el controlador de redirección con `uap-java`. Se reutilizan sus reglas para reconocer navegadores y sistemas. Se envían las dos familias en el `ClickLoggedEvent` solo si se puede redirigir el enlace. Así se evita guardar la cabecera incluso en la tabla que utiliza Spring Modulith para reenviar eventos pendientes.

Si falta la cabecera se usa `Unknown` para ambas familias. Si se reconoce una sola familia se conserva ese dato y se usa `Unknown` para la otra. Si se recibe un evento antiguo sin estos campos se aplican los mismos valores por defecto.

### Actualización y consulta de los recuentos

Se guarda una fila en `client_count` por cada combinación de enlace, navegador y plataforma. Cuando llega otro clic de la misma pareja se incrementa la fila con el mismo tipo de operación que ya se utiliza para el total de clics. Se comprueba el `eventId` antes de actualizar ambos contadores y se hacen las dos escrituras dentro de la misma transacción. Se mantiene el plazo de conservación de identificadores definido en el [ADR 0002](0002-atomic-upserts.md).

Al crear un enlace se prepara su fila de estadísticas dentro de la transacción de creación. Así se puede consultar el enlace sin clics en cuanto se recibe el `201`. Si falla esa escritura también se revierte la creación del enlace. Los clics se siguen procesando de forma asíncrona.

Para consultar las estadísticas se leen el total y las parejas de un enlace en una sola consulta. Se recorre el resultado y se suma cada contador en los dos mapas. Si el total incluye clics previos a la detección, se añade la diferencia a `Unknown` en ambos mapas.

### Puertos y adaptadores

El controlador de redirección y el controlador de estadísticas son adaptadores primarios. Usan los puertos primarios `RedirectShortUrl`, `GetLinkStats` y `GetClientStats`. El listener de clics usa el puerto primario `UpdateLinkStats`. La aplicación de analítica usa el puerto secundario `LinkStatsStore`, que tiene un adaptador de persistencia JPA.

## Consecuencias

- Los recuentos de ambas réplicas están en la misma base de datos y se pueden consultar sin recorrer el historial de clics.
- El procesamiento del clic es asíncrono, así que los recuentos pueden tardar un breve intervalo en reflejar una visita nueva.
- Se mantiene una fila por combinación de enlace, navegador y plataforma, además de los identificadores de eventos procesados durante el periodo de retención.

## Alternativas consideradas

| Option | Why rejected |
| --- | --- |
| Reconocer navegadores con reglas escritas a mano | Habría que mantener los patrones al aparecer nuevas versiones y nuevos navegadores |
| Agrupar todo el historial en cada consulta | Cada lectura tendría que volver a recorrer los clics del enlace |
| Guardar los recuentos en memoria | Cada réplica tendría una parte del recuento y los datos se perderían al reiniciar |

## Evidencias (defensa)

- [x] **Code / PR link:** [ClientDetector](../../src/main/kotlin/es/unizar/urlshortener/links/adapters/web/ClientDetector.kt), [LinkStatsListener](../../src/main/kotlin/es/unizar/urlshortener/analytics/adapters/events/LinkStatsListener.kt) y [JpaLinkStatsStore](../../src/main/kotlin/es/unizar/urlshortener/analytics/adapters/persistence/JpaLinkStatsStore.kt).
- [x] **Test or command:** `.\gradlew.bat check` terminó con `BUILD SUCCESSFUL`. Para repetir las pruebas de esta decisión, ejecutar `./gradlew test --tests '*ClientStatsFlowTests' --tests '*LinkStatsConcurrencyTests'`. Cubren las respuestas HTTP, los recuentos, los clics antiguos, la ausencia de la cabecera original y la reentrega de eventos.
- [x] **Scale evidence:** Con `docker compose up -d --build --wait` se registró un clic en cada réplica y se leyeron los recuentos por Nginx. El procedimiento y el resultado están en la [ficha 0005](../features/0005-browser-and-platform-detection.md).
