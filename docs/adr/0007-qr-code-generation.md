# ADR 0007: Generación asíncrona de códigos QR

- **Estado:** Aceptado
- **Fecha:** 2026-11-26
- **Responsables:** Grupo k / ficha [`0007`](../features/0007-qr-code-generator.md)

## Contexto

La ficha 0007 añade una representación PNG de una URL corta en
`GET /api/link/{hash}/qr`. La feature pertenece a `links`, no necesita comunicarse con otros
módulos y tiene peso 8. Ese peso exige ejecutar el trabajo de generación de forma asíncrona.

La representación no debe cambiar la redirección existente ni contar como un clic. Debe contener
la URL corta pública devuelta en `Location` al crear el enlace. También debe respetar la caché de
redirecciones y el estado de una URL administrable o caducada, para conservar los `404` y `410`
que ya expone `links`.

## Decisión

1. Usaremos ZXing (`core` y `javase`) para codificar únicamente PNG. No se ofrecerán SVG ni
   códigos QR Base64 en las respuestas de creación.
2. El módulo `links` generará la imagen bajo demanda en un caso de uso asíncrono con `@Async` y
   `CompletableFuture`. La imagen no se guardará en PostgreSQL, Redis ni memoria entre
   peticiones.
3. El adaptador web servirá el PNG en `GET /api/link/{hash}/qr` y declarará `image/png` como
   representación producida. Aceptará `image/png`, `image/*`, `*/*` o la ausencia de `Accept`;
   una representación incompatible devolverá `406 application/problem+json`. `GET /{hash}`
   queda reservado para la redirección normal con `307`.
4. Para comprobar que la URL sigue activa, se reutiliza el método de resolución de links, que también utiliza la caché de redirecciones. Solo la operación de redirección publicará ClickLoggedEvent, pedir un QR no registrará un clic ni incrementará las estadísticas.

## Consecuencias

- La codificación del PNG se ejecuta de forma asíncrona, por lo que no bloquea el hilo que recibe la petición.
- Como los códigos QR se generan cuando se solicitan y no se almacenan, no es necesario sincronizarlos entre las dos réplicas.
- Se añade la dependencia especializada ZXing y un adaptador secundario de codificación, por lo
  que deben mantenerse los estereotipos hexagonales y `ModularityTests` en verde.
- Las pruebas HTTP comprueban la negociación de contenido, los `404`, `406` y `410`, la URL
  pública codificada y que un QR no publica un evento de clic.

## Alternativas consideradas

| Opción | Por qué se descarta |
| --- | --- |
| Generar el PNG de forma síncrona en el controlador | No cumple el nivel asíncrono exigido por el peso 8. |
| Guardar o cachear los PNG | Añade invalidación y estado compartido sin necesidad para una imagen pequeña generada bajo demanda. |
| Incluir Base64 en `POST /api/link` | Cambia una respuesta de creación existente y puede entrar en conflicto con otras features. |
| Ofrecer SVG además de PNG | Amplía el contrato sin aportar nada a los criterios de aceptación. |
| Publicar un evento de clic al pedir el QR | Generar una representación no es una redirección y alteraría las estadísticas de la 0004. |

## Evidencias (defensa)

- [x] Código: `links.application.QrCodeService`, `links.adapters.qr.ZxingQrCodeEncoder` y
  `links.adapters.web.LinkController`; ficha [`0007`](../features/0007-qr-code-generator.md).
- [x] Pruebas: `QrCodeFlowTests`, `QrCodeServiceTests`, `ModularityTests` y `./gradlew check`.
- [x] Demostración: tras `./gradlew bootJar` y `docker compose up --build`, Nginx devolvió PNG
  `200` de 256 × 256 para el endpoint QR con los `Accept` admitidos. El PNG decodificó la misma
  URL pública de `Location`; `app1` y `app2` generaron esa misma URL corta.
