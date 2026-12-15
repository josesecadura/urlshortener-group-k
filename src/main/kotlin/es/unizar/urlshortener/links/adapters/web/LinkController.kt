package es.unizar.urlshortener.links.adapters.web

import es.unizar.urlshortener.links.application.CreateShortUrl
import es.unizar.urlshortener.links.application.DeactivateManagedShortUrl
import es.unizar.urlshortener.links.application.GenerateQrCode
import es.unizar.urlshortener.links.application.InvalidManagementKeyException
import es.unizar.urlshortener.links.application.InvalidUrlException
import es.unizar.urlshortener.links.application.LinkNotFoundException
import es.unizar.urlshortener.links.application.RedirectShortUrl
import es.unizar.urlshortener.links.application.ResolveShortUrl
import es.unizar.urlshortener.links.application.UrlDeactivatedException
import es.unizar.urlshortener.links.application.UrlExpiredException
import jakarta.validation.constraints.Future
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.servlet.support.ServletUriComponentsBuilder
import java.net.URI
import java.time.Instant
import java.util.concurrent.CompletableFuture

data class ShortUrlResponse(
    val url: String,
    val hash: String,
    val managementKey: String,
)

@RestController
class LinkController(
    private val createShortUrl: CreateShortUrl,
    private val deactivateManagedShortUrl: DeactivateManagedShortUrl,
    private val redirectShortUrl: RedirectShortUrl,
    private val resolveShortUrl: ResolveShortUrl,
    private val generateQrCode: GenerateQrCode,
    private val clientDetector: ClientDetector,
) {
    @PostMapping(
        "/api/link",
        consumes = [MediaType.APPLICATION_FORM_URLENCODED_VALUE, MediaType.MULTIPART_FORM_DATA_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun create(
        @RequestParam url: String,
        @RequestParam(required = false) @Future expirationTime: Instant?,
        // se utiliza @Future para asegurarse de que la fecha de expiracion sea posterior al momento de añadir a la BD
    ): ResponseEntity<ShortUrlResponse> {
        val created = createShortUrl.create(url, expirationTime)
        val location = shortUrl(created.hash)
        // La respuesta contiene la única copia de la clave que recibe el usuario.
        return ResponseEntity
            .created(location)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(ShortUrlResponse(url = location.toString(), hash = created.hash, managementKey = created.managementKey))
    }

    @DeleteMapping("/api/link/{hash}")
    fun deactivate(
        @PathVariable hash: String,
        @RequestHeader(name = "X-Management-Key", required = false) managementKey: String?,
    ): ResponseEntity<Void> {
        // Si falta la cabecera, la clave vacía tampoco coincide con el resumen guardado.
        deactivateManagedShortUrl.deactivate(hash, managementKey.orEmpty())
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/{hash}")
    fun redirect(
        @PathVariable hash: String,
        @RequestHeader(name = HttpHeaders.USER_AGENT, required = false) userAgent: String?,
    ): ResponseEntity<Void> {
        // Se lee la cabecera aquí para que el texto completo no llegue al evento
        val redirection = redirectShortUrl.redirect(hash, clientDetector.detect(userAgent))
        val headers = HttpHeaders()
        headers.location = URI.create(redirection.target)
        return ResponseEntity(headers, HttpStatus.TEMPORARY_REDIRECT)
    }

    @GetMapping(
        value = ["/api/link/{hash}/qr"],
        produces = [MediaType.IMAGE_PNG_VALUE],
    )
    fun qrCode(
        @PathVariable hash: String,
    ): CompletableFuture<ResponseEntity<ByteArray>> {
        resolveShortUrl.resolve(hash)
        return generateQrCode.generate(shortUrl(hash).toString()).thenApply { png ->
            ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(png)
        }
    }

    private fun shortUrl(hash: String): URI =
        ServletUriComponentsBuilder
            .fromCurrentContextPath()
            .path("/{hash}")
            .buildAndExpand(hash)
            .toUri()

    @ExceptionHandler(InvalidUrlException::class)
    fun invalidUrl(ex: InvalidUrlException): ResponseEntity<ProblemDetail> {
        val detail = ex.message ?: "invalid url"
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail)
        problem.title = "Bad Request"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        problem.setProperty("error", detail)
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem)
    }

    @ExceptionHandler(InvalidManagementKeyException::class)
    fun forbidden(ex: InvalidManagementKeyException): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.message ?: "Invalid management key")
        problem.title = "Forbidden"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(problem)
    }

    @ExceptionHandler(LinkNotFoundException::class)
    fun notFound(ex: LinkNotFoundException): ResponseEntity<ProblemDetail> {
        val detail = ex.message ?: "not found"
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail)
        problem.title = "Not Found"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        problem.setProperty("error", detail)
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem)
    }

    // Respondemos con 410 para diferenciar una URL desactivada de una inexistente
    @ExceptionHandler(UrlDeactivatedException::class)
    fun deactivated(ex: UrlDeactivatedException): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.GONE, ex.message ?: "Link deactivated")
        problem.title = "Gone"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        return ResponseEntity.status(HttpStatus.GONE).body(problem)
    }

    @ExceptionHandler(UrlExpiredException::class)
    fun expiredUrl(ex: UrlExpiredException): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.GONE, ex.message ?: "Link expired")
        problem.title = "Gone"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        return ResponseEntity.status(HttpStatus.GONE).body(problem)
    }

    // excepcion causada por el future. Si al comprobar fecha no cumple formato o es antigua
    @ExceptionHandler(HandlerMethodValidationException::class)
    fun futureException(ex: HandlerMethodValidationException): ResponseEntity<ProblemDetail> {
        val mensajeExcepcion = ex.parameterValidationResults.joinToString()
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, mensajeExcepcion)
        // ?:"ExpirationTime have to be a future date, in format ISO8601")
        problem.title = "Bad request"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem)
    }

    // si se introduce una fecha que no es de tipo Instant salta excepcion MethodArgumentTypeMismatchException
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun futureException(ex: MethodArgumentTypeMismatchException): ResponseEntity<ProblemDetail> {
        val problem =
            ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Parameter " + ex.name + " is invalid, must be a valid " + ex.requiredType?.name + " in format ISO8601, received " +
                    ex.value,
            )
        problem.title = "Bad request"
        problem.type = URI.create("about:blank")
        problem.instance = ServletUriComponentsBuilder.fromCurrentRequestUri().build().toUri()
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem)
    }
}
