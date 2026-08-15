package dev.hrutvik.devtile.proxy

import android.net.Network
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Pre-flight check: is this proxy actually usable right now?
 *
 * Two stages, because "something is listening" is a much weaker claim than
 * "this is a working proxy". A TCP connect only proves a port is open — it would
 * happily pass an SSH daemon. So after connecting we speak proxy at it and
 * require a well-formed HTTP status line back. A real proxy answers a CONNECT
 * with 200, or with 403/405/407 if it dislikes the target or wants auth; all of
 * those prove it's an HTTP proxy, which is what we need to know.
 *
 * The probe is deliberately pinned to [network]: DNS and the connection must go
 * over the Wi-Fi we're joining, not over mobile data, or we would happily
 * "verify" a LAN proxy we cannot reach once the proxy is live.
 *
 * Blocking. Never call from the main thread.
 */
object ProxyProbe {

    const val DEFAULT_TIMEOUT_MS = 2500

    /** Target for the CONNECT probe. Never actually connected to end-to-end. */
    private const val PROBE_TARGET = "example.com:443"

    sealed interface Result {
        /** The port is open and it speaks HTTP proxy. */
        data class Working(val millis: Long, val status: String) : Result

        /** The port is open but nothing proxy-shaped came back. */
        data class NotAProxy(val millis: Long, val detail: String) : Result

        /** Couldn't even open the socket. */
        data class Unreachable(val reason: String) : Result

        val ok: Boolean get() = this is Working

        /** One line, fit for a toast or the "last action" row. */
        val summary: String
            get() = when (this) {
                is Working -> "answered in ${millis}ms ($status)"
                is NotAProxy -> "port open but not an HTTP proxy ($detail)"
                is Unreachable -> reason
            }
    }

    fun probe(
        network: Network?,
        address: ProxyAddress,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): Result {
        val started = System.nanoTime()
        val host = address.host.removeSurrounding("[", "]")

        val resolved = try {
            // Resolve on the target network so a LAN-only name resolves correctly.
            network?.getByName(host) ?: java.net.InetAddress.getByName(host)
        } catch (e: Exception) {
            return Result.Unreachable("can't resolve ${address.host}")
        }

        return try {
            val socket = network?.socketFactory?.createSocket() ?: Socket()
            socket.use {
                it.connect(InetSocketAddress(resolved, address.port), timeoutMs)
                it.soTimeout = timeoutMs
                speakProxy(it, started)
            }
        } catch (e: java.net.SocketTimeoutException) {
            Result.Unreachable("timed out after ${timeoutMs}ms")
        } catch (e: java.net.ConnectException) {
            Result.Unreachable("connection refused")
        } catch (e: java.net.NoRouteToHostException) {
            Result.Unreachable("no route to ${address.host}")
        } catch (e: Exception) {
            Result.Unreachable(e.javaClass.simpleName)
        }
    }

    private fun speakProxy(socket: Socket, startedNanos: Long): Result {
        val request = buildString {
            append("CONNECT $PROBE_TARGET HTTP/1.1\r\n")
            append("Host: $PROBE_TARGET\r\n")
            append("Proxy-Connection: close\r\n")
            append("\r\n")
        }
        socket.getOutputStream().apply {
            write(request.toByteArray())
            flush()
        }

        val line = try {
            BufferedReader(InputStreamReader(socket.getInputStream())).readLine()
        } catch (e: java.net.SocketTimeoutException) {
            null
        }
        val millis = (System.nanoTime() - startedNanos) / 1_000_000

        return when {
            line == null -> Result.NotAProxy(millis, "no response")
            line.startsWith("HTTP/") -> Result.Working(millis, line.trim().take(40))
            else -> Result.NotAProxy(millis, line.trim().take(30))
        }
    }
}
