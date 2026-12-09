# URL Shortener

Acortador de URLs desarrollado para la asignatura de Ingeniería Web de la Universidad de Zaragoza.

El proyecto está implementado como un monolito modular con Spring Boot, Spring Modulith y arquitectura hexagonal. El producto completo se despliega mediante Docker Compose, con dos réplicas de la aplicación detrás de Nginx.

La infraestructura incluye PostgreSQL como base de datos, Redis para la caché compartida de redirecciones y RabbitMQ para los flujos de mensajería asíncrona.

## Requisitos

- Java 25.
- Docker y Docker Compose para ejecutar el producto completo, los tests con Testcontainers y la prueba de carga mediante Compose.
- k6, únicamente si se desea ejecutar la prueba de carga desde el equipo anfitrión.

## Arranque local

Para desarrollo se utiliza HSQLDB en memoria, sin necesidad de arrancar la infraestructura Docker:

```bash
./gradlew bootRun
```

La API queda accesible en `http://localhost:8080`.

El proyecto no incluye una interfaz web ni una página de inicio. Al abrir `http://localhost:8080/` en el navegador se muestra la respuesta de error porque esa ruta no corresponde a ningún endpoint. El servicio se utiliza mediante las peticiones HTTP descritas más adelante.

## Producto completo con Docker Compose

El producto evaluable incluye PostgreSQL, Redis, RabbitMQ, dos réplicas de la aplicación y Nginx como punto de entrada.

Para construir y arrancar la aplicación:

```bash
./gradlew bootJar
docker compose up --build
```

Nginx expone la API en `http://localhost:8080` y distribuye las peticiones entre las dos réplicas, que utilizan por defecto los perfiles Spring `docker,broker`.

Para ejecutar los servicios en segundo plano:

```bash
docker compose up --build -d
```

Para detener los servicios:

```bash
docker compose down
```

## Endpoints principales

| Método | Ruta | Descripción |
| --- | --- | --- |
| `POST` | `/api/link` | Crea una URL corta. Recibe `url` como formulario y admite `expirationTime` opcional. |
| `GET` | `/{hash}` | Redirige temporalmente a la URL original mediante HTTP `307`. |
| `GET` | `/api/link/{hash}/qr` | Genera un código QR PNG con la URL corta pública. |
| `DELETE` | `/api/link/{hash}` | Desactiva una URL mediante la cabecera `X-Management-Key`. |
| `GET` | `/api/stats/{hash}` | Consulta las estadísticas de clics de una URL. |
| `GET` | `/api/stats/{hash}/clients` | Consulta estadísticas agregadas por navegador y plataforma. |

### Ejemplo de creación

```bash
curl -i -X POST http://localhost:8080/api/link \
  --data-urlencode 'url=https://example.com'
```

La respuesta incluye la URL corta pública, su identificador (`hash`) y la clave de gestión correspondiente. La clave se entrega una única vez y debe conservarse para poder desactivar posteriormente el enlace.

### Ejemplo de redirección

Sustituye `{hash}` por el identificador obtenido al crear el enlace:

```bash
curl -i http://localhost:8080/{hash}
```

Una URL activa devuelve HTTP `307`, con la dirección original en la cabecera `Location`.

### Ejemplo de generación del QR

```bash
curl -o qr.png http://localhost:8080/api/link/{hash}/qr
```

El archivo generado contiene un código QR que codifica la URL corta pública.

## Tests y calidad

El proyecto incorpora pruebas unitarias, de integración y de concurrencia, incluidas pruebas con Testcontainers para los componentes que requieren servicios reales.

```bash
./gradlew test
./gradlew check
./gradlew ktlintFormat
```

`./gradlew check` ejecuta:

- ktlint para el formato y estilo del código Kotlin.
- detekt para el análisis estático.
- JUnit y Testcontainers para las pruebas automatizadas.
- Spring Modulith y jMolecules para verificar los límites modulares y la arquitectura hexagonal.
- JaCoCo para comprobar una cobertura mínima del 60 %.

Los informes de cobertura de JaCoCo se generan en `build/reports/jacoco/`.

## Prueba de carga

La prueba de carga está implementada en `scripts/load.k6.js` y verifica, entre otras operaciones, la creación de URLs cortas mediante HTTP `201` y las redirecciones mediante HTTP `307`.

Primero se debe arrancar el producto completo. Después, en otra terminal, se ejecuta k6 dentro de la red de Compose:

```bash
docker compose --profile load run --rm k6
```

También puede ejecutarse desde el equipo anfitrión si k6 está instalado:

```bash
BASE_URL=http://localhost:8080 k6 run scripts/load.k6.js
```

Para modificar el número de usuarios virtuales y la duración de la prueba en Compose:

```bash
docker compose --profile load run --rm -e VUS=10 -e DURATION=1m k6
```

## Arquitectura

La aplicación sigue una arquitectura de monolito modular con Spring Modulith, organizada principalmente en tres módulos:

| Módulo | Responsabilidad |
| --- | --- |
| `links` | Creación, redirección, gestión y generación de códigos QR de las URLs cortas. |
| `clicks` | Registro de los clics sobre las URLs. |
| `analytics` | Consulta y agregación de estadísticas de uso. |

Cada módulo aplica arquitectura hexagonal mediante puertos y adaptadores, utilizando las anotaciones de jMolecules. La comunicación entre módulos utiliza eventos de dominio cuando corresponde, y `ModularityTests` verifica los límites arquitectónicos.

## Infraestructura

- PostgreSQL: persistencia de URLs, clics, estadísticas y publicaciones de eventos.
- Redis: caché compartida de redirecciones, con invalidación entre réplicas.
- RabbitMQ: mensajería asíncrona para los flujos que requieren un broker externo.
- Nginx: balanceo de carga entre las dos réplicas de la aplicación.
- Docker Compose: despliegue integrado de la infraestructura y los servicios.

## Documentación

- [`docs/features/`](docs/features/README.md): funcionalidades implementadas, criterios de aceptación, evidencias de escalabilidad, calidades y declaración de uso de IA.
- [`docs/adr/`](docs/adr/README.md): decisiones arquitectónicas, alternativas consideradas y evidencias de implementación.

Las fichas y los ADR permiten relacionar las decisiones adoptadas con el código y las pruebas que las demuestran.
