package dev.cluvex.zedsecure.platform

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SamVPN «انتقال به تلویزیون»: a one-shot LAN hand-off of subscription links / server links from a phone to a TV.
 *
 * Receiver (TV): a tiny HTTP/1.1 server on a random port with a one-time 6-character code. It accepts exactly one
 * `POST /transfer` whose `X-SamVPN-Code` header matches, with a body of at most [MAX_BODY] bytes, then stops. It also
 * stops after [TTL_MS] or after [MAX_BAD_CODES] wrong codes. Everything else gets 404 and is ignored.
 * Sender (phone): plain socket POST to the receiver's LAN address. Pure java.net, so it runs (and is tested) on any JVM.
 */
object TvTransfer {
    const val SCHEME = "samvpn-tv://"
    const val MAX_BODY = 256 * 1024
    const val TTL_MS = 5 * 60_000L
    const val MAX_BAD_CODES = 12
    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val HEADER_LIMIT = 8 * 1024

    data class Target(val host: String, val port: Int, val code: String) {
        val url: String get() = "$SCHEME$host:$port/$code"
    }

    enum class SendResult { Ok, WrongCode, Unreachable, Timeout, Rejected, TooLarge, Expired }

    /** Parses `samvpn-tv://192.168.1.5:41234/K7P2QX` or a typed "192.168.1.5:41234" + code. */
    fun parse(text: String, typedCode: String? = null): Target? {
        val t = text.trim().removePrefix(SCHEME).trim().trimEnd('/')
        val hostPort = t.substringBefore('/')
        val code = (typedCode?.trim()?.takeIf { it.isNotEmpty() } ?: t.substringAfter('/', "")).uppercase().filter { it.isLetterOrDigit() }
        val host = hostPort.substringBeforeLast(':').trim()
        val port = hostPort.substringAfterLast(':', "").trim().toIntOrNull() ?: return null
        if (port !in 1..65535 || code.length != 6) return null
        if (!isLanIpv4(host)) return null
        return Target(host, port, code)
    }

    /** Only private/LAN IPv4 literals: the hand-off never leaves the local network. */
    fun isLanIpv4(host: String): Boolean {
        val p = host.split('.').map { it.toIntOrNull() ?: return false }
        if (p.size != 4 || p.any { it !in 0..255 }) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) ||
            (p[0] == 169 && p[1] == 254) || p[0] == 127 || (p[0] == 100 && p[1] in 64..127)
    }

    fun newCode(random: SecureRandom = SecureRandom()): String =
        String(CharArray(6) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })

    class Receiver internal constructor(
        private val server: ServerSocket,
        val host: String,
        val code: String,
        private val onPayload: (String) -> Boolean,
        private val onFinish: (Boolean) -> Unit,
        private val ttlMs: Long,
    ) {
        val port: Int get() = server.localPort
        val target: Target get() = Target(host, port, code)
        private val stopped = AtomicBoolean(false)
        private var badCodes = 0
        val deadline: Long = System.currentTimeMillis() + ttlMs

        internal fun run() {
            var success = false
            try {
                server.soTimeout = 1_000
                while (!stopped.get() && System.currentTimeMillis() < deadline) {
                    val client = try {
                        server.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    if (handle(client)) {
                        success = true
                        break
                    }
                    if (badCodes >= MAX_BAD_CODES) break
                }
            } catch (_: Exception) {
            } finally {
                stop()
                onFinish(success)
            }
        }

        /** True when the transfer succeeded. */
        private fun handle(socket: Socket): Boolean = socket.use { s ->
            runCatching {
                s.soTimeout = 8_000
                val input = s.getInputStream()
                val head = readHead(input) ?: return@runCatching respond(s, 400, "bad request").let { false }
                val lines = head.split("\r\n")
                val request = lines.first().split(' ')
                val headers = lines.drop(1).mapNotNull { line ->
                    val i = line.indexOf(':')
                    if (i <= 0) null else line.substring(0, i).trim().lowercase() to line.substring(i + 1).trim()
                }.toMap()
                if (request.size < 2) return@runCatching respond(s, 400, "bad request").let { false }
                if (request[0] == "GET" && request[1] == "/ping") return@runCatching respond(s, 200, "samvpn").let { false }
                if (request[0] != "POST" || request[1] != "/transfer") return@runCatching respond(s, 404, "not found").let { false }
                val given = headers["x-samvpn-code"].orEmpty().uppercase()
                if (!constantTimeEquals(given, code)) {
                    badCodes++
                    return@runCatching respond(s, 403, "wrong code").let { false }
                }
                val length = headers["content-length"]?.toIntOrNull() ?: return@runCatching respond(s, 411, "length required").let { false }
                if (length <= 0 || length > MAX_BODY) return@runCatching respond(s, 413, "too large").let { false }
                val body = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(body, read, length - read)
                    if (n < 0) break
                    read += n
                }
                if (read != length) return@runCatching respond(s, 400, "short body").let { false }
                val ok = runCatching { onPayload(body.decodeToString()) }.getOrDefault(false)
                respond(s, if (ok) 200 else 422, if (ok) "ok" else "nothing to import")
                ok
            }.getOrDefault(false)
        }

        fun stop() {
            if (stopped.compareAndSet(false, true)) runCatching { server.close() }
        }

        val isStopped: Boolean get() = stopped.get()
    }

    /** Starts a receiver on [host] (the LAN address shown in the QR). Null when no socket could be opened. */
    fun startReceiver(
        host: String,
        onPayload: (String) -> Boolean,
        onFinish: (Boolean) -> Unit,
        ttlMs: Long = TTL_MS,
    ): Receiver? = runCatching {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), 0), 8)
        Receiver(server, host, newCode(), onPayload, onFinish, ttlMs).also { r ->
            Thread({ r.run() }, "samvpn-tv-receiver").apply { isDaemon = true }.start()
        }
    }.getOrNull()

    /** Blocking POST of [payload] to [target]. [prepare] can bind the socket to the Wi-Fi network first. */
    fun send(target: Target, payload: String, prepare: (Socket) -> Unit = {}, connectTimeoutMs: Int = 6_000): SendResult {
        val body = payload.encodeToByteArray()
        if (body.size > MAX_BODY) return SendResult.TooLarge
        return try {
            Socket().use { s ->
                runCatching { prepare(s) }
                s.connect(InetSocketAddress(target.host, target.port), connectTimeoutMs)
                s.soTimeout = 20_000
                val head = "POST /transfer HTTP/1.1\r\nHost: ${target.host}:${target.port}\r\n" +
                    "X-SamVPN-Code: ${target.code}\r\nContent-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                val out = s.getOutputStream()
                out.write(head.encodeToByteArray())
                out.write(body)
                out.flush()
                val status = readHead(s.getInputStream())?.lineSequence()?.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull()
                when (status) {
                    200 -> SendResult.Ok
                    403 -> SendResult.WrongCode
                    413 -> SendResult.TooLarge
                    null -> SendResult.Expired
                    else -> SendResult.Rejected
                }
            }
        } catch (_: SocketTimeoutException) {
            SendResult.Timeout
        } catch (_: java.net.ConnectException) {
            SendResult.Unreachable
        } catch (_: java.net.NoRouteToHostException) {
            SendResult.Unreachable
        } catch (_: Exception) {
            SendResult.Unreachable
        }
    }

    private fun readHead(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var last4 = 0
        while (buf.size() < HEADER_LIMIT) {
            val b = input.read()
            if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return buf.toString(Charsets.UTF_8.name()).removeSuffix("\r\n\r\n")
        }
        return null
    }

    private fun respond(s: Socket, code: Int, text: String) {
        val body = text.encodeToByteArray()
        val reason = when (code) { 200 -> "OK"; 403 -> "Forbidden"; 404 -> "Not Found"; 413 -> "Payload Too Large"; 422 -> "Unprocessable"; else -> "Error" }
        runCatching {
            s.getOutputStream().apply {
                write("HTTP/1.1 $code $reason\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".encodeToByteArray())
                write(body)
                flush()
            }
        }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var r = 0
        for (i in a.indices) r = r or (a[i].code xor b[i].code)
        return r == 0
    }
}
