package dev.hrutvik.devtile.proxy

/**
 * A proxy host and port.
 *
 * Unlike the upstream proxy-toggle app, [host] is not restricted to an IPv4
 * literal — a hostname is equally valid, which is what most corporate proxies
 * actually hand out. The platform stores the host as an opaque string, so
 * whether it resolves is a DNS question, not a settings one.
 */
data class ProxyAddress(val host: String, val port: Int) {

    override fun toString() = "$host:$port"

    /** True when [host] is a literal address rather than a name needing DNS. */
    val isLiteral: Boolean
        get() = ProxyAddress.isIpv4Literal(host) || host.startsWith("[")

    companion object {

        const val DEFAULT_PORT = 8888

        private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

        /**
         * A DNS name: dot-separated labels, each 1-63 chars of alphanumerics and
         * inner hyphens. A single label ("proxy") is allowed — intranet proxies
         * are routinely addressed that way.
         */
        private val HOSTNAME = Regex(
            """^(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?""" +
                """(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$"""
        )

        fun isIpv4Literal(value: String): Boolean {
            val m = IPV4.matchEntire(value) ?: return false
            return m.groupValues.drop(1).all { (it.toIntOrNull() ?: 256) in 0..255 }
        }

        fun isValidHost(value: String): Boolean = when {
            value.isEmpty() -> false
            isIpv4Literal(value) -> true
            value.startsWith("[") && value.endsWith("]") -> value.length > 2
            else -> HOSTNAME.matches(value)
        }

        /**
         * Accepts what a person would actually paste:
         *   192.168.1.5:8888
         *   proxy.corp.example.com:3128
         *   http://proxy.corp.example.com:8080/
         *   proxy.corp.example.com        (falls back to [DEFAULT_PORT])
         *
         * Returns null in [ParseResult.error] on success, and vice versa.
         */
        fun parse(raw: String): ParseResult {
            var value = raw.trim()
            if (value.isEmpty()) return ParseResult.error("Enter a proxy address")

            // Tolerate a full URL: drop the scheme, then anything from the path on.
            value = value.substringAfter("://")
            value = value.substringBefore('/')
            if (value.isEmpty()) return ParseResult.error("Enter a proxy address")

            // Split host from port, taking care not to trip over IPv6 colons.
            val host: String
            val portText: String?
            if (value.startsWith("[")) {
                val close = value.indexOf(']')
                if (close < 0) return ParseResult.error("Unclosed [ in IPv6 address")
                host = value.substring(0, close + 1)
                val rest = value.substring(close + 1)
                portText = if (rest.startsWith(":")) rest.drop(1) else null
            } else {
                val colon = value.lastIndexOf(':')
                if (colon >= 0) {
                    host = value.substring(0, colon)
                    portText = value.substring(colon + 1)
                } else {
                    host = value
                    portText = null
                }
            }

            if (!isValidHost(host)) {
                return ParseResult.error("\"$host\" isn't a valid IP or hostname")
            }

            val port = when {
                portText.isNullOrEmpty() -> DEFAULT_PORT
                else -> portText.toIntOrNull()
                    ?: return ParseResult.error("Port \"$portText\" isn't a number")
            }
            if (port !in 1..65535) return ParseResult.error("Port must be 1-65535")

            return ParseResult(ProxyAddress(host, port), null)
        }
    }

    /** Success carries [address]; failure carries [error]. Exactly one is non-null. */
    data class ParseResult(val address: ProxyAddress?, val error: String?) {
        companion object {
            fun error(message: String) = ParseResult(null, message)
        }
    }
}
