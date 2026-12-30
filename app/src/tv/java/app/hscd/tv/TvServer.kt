package app.hscd.tv

import app.hscd.utils.Diag
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom

/** Where incoming files go. */
interface TvStore {
    interface Entry {
        val out: OutputStream
        /** Keep the file. */
        fun finish()
        /** Throw away what was written. */
        fun discard()
    }

    fun create(name: String): Entry
}

/** A file that someone shared from the TV. */
class Offer(val name: String, val open: () -> InputStream)

data class Incoming(val name: String, val percent: Int, val failed: Boolean = false)

/**
 * A small web page for phones on the same network. Its address holds a random [code] that is only
 * shown on the TV, so others on the network can't send files or see what is shared.
 */
class TvServer(private val store: TvStore, private val tvName: String, val code: String = newCode()) {
    private val _incoming = MutableStateFlow<Incoming?>(null)
    val incoming = _incoming.asStateFlow()

    private val _received = MutableStateFlow(0)
    /** Goes up each time a file has arrived. */
    val received = _received.asStateFlow()

    val offers = MutableStateFlow<List<Offer>>(emptyList())

    private var server: EmbeddedServer<*, *>? = null
    var port = 0
        private set

    /** Prefers a fixed port, so the address stays the same while typing it. */
    fun start(preferredPort: Int = PORT) {
        for (p in listOf(preferredPort, 0)) {
            try {
                val s = build(p).start(wait = false)
                server = s
                port = runBlocking { s.engine.resolvedConnectors().first().port }
                return
            } catch (e: Exception) {
                Diag.log("tv: could not listen", e)
                if (p == 0) throw e
            }
        }
    }

    fun stop() {
        server?.stop(100, 500)
        server = null
    }

    private fun build(listenPort: Int) = embeddedServer(Netty, configure = {
        connector { port = listenPort }
    }) {
        routing {
            get("/{code}") {
                if (!call.allowed()) return@get
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.respondText(TvPage.html(tvName, code, offers.value.map { it.name }), ContentType.Text.Html)
            }
            put("/{code}/send") {
                if (!call.allowed()) return@put
                call.receiveFile()
            }
            get("/{code}/get/{index}") {
                if (!call.allowed()) return@get
                val offer = call.parameters["index"]?.toIntOrNull()?.let { offers.value.getOrNull(it) }
                if (offer == null) {
                    call.respondText("Gone", status = HttpStatusCode.NotFound)
                    return@get
                }
                call.response.header(
                    HttpHeaders.ContentDisposition,
                    ContentDisposition.Attachment.withParameter(
                        ContentDisposition.Parameters.FileName, offer.name
                    ).toString()
                )
                call.respondOutputStream(ContentType.Application.OctetStream) {
                    offer.open().use { it.copyTo(this, BUFFER) }
                }
            }
        }
    }

    private suspend fun ApplicationCall.allowed(): Boolean {
        if (parameters["code"].equals(code, ignoreCase = true)) return true
        respondText("Not found. Check the address on the TV.", status = HttpStatusCode.NotFound)
        return false
    }

    private suspend fun ApplicationCall.receiveFile() {
        val name = cleanName(request.queryParameters["name"])
        val total = request.contentLength()
        _incoming.value = Incoming(name, 0)
        val ok = withContext(Dispatchers.IO) {
            var entry: TvStore.Entry? = null
            try {
                entry = store.create(name)
                val channel = receiveChannel()
                val buffer = ByteArray(BUFFER)
                var done = 0L
                entry.out.use { out ->
                    while (true) {
                        val n = channel.readAvailable(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total != null && total > 0) {
                            _incoming.value = Incoming(name, (100 * done / total).toInt())
                        }
                    }
                }
                check(total == null || done == total) { "only $done of $total bytes" }
                entry.finish()
                true
            } catch (e: Throwable) {
                Diag.log("tv: receive failed: ${e.javaClass.simpleName}")
                runCatching { entry?.discard() }
                _incoming.value = Incoming(name, 0, failed = true)
                if (e is kotlinx.coroutines.CancellationException) throw e
                false
            }
        }
        if (ok) {
            _incoming.value = null
            _received.value++
            respondText("ok")
        } else {
            respondText("failed", status = HttpStatusCode.InternalServerError)
        }
    }

    companion object {
        const val PORT = 8765
        private const val BUFFER = 128 * 1024

        // Easy to read across a room: no 0/o, 1/l/i.
        private const val LETTERS = "abcdefghjkmnpqrstuvwxyz23456789"

        fun newCode(): String = SecureRandom().let { r ->
            String(CharArray(6) { LETTERS[r.nextInt(LETTERS.length)] })
        }

        fun cleanName(raw: String?): String = raw.orEmpty()
            .substringAfterLast('/').substringAfterLast('\\')
            .filter { !it.isISOControl() }.trim().trimStart('.').takeLast(120)
            .ifBlank { "file" }
    }
}
