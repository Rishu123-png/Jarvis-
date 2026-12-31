package com.jarvis.assistant.data

import java.net.URL
import java.util.Locale

/**
 * The one rule for which addresses fetched content may touch.
 *
 * `WebRead` has always followed this rule for pages it reads (https only, never a local address,
 * every redirect hop judged again) — but the downloader and the webhook step each grew their own
 * looser version, and a voice-planned `download` step could therefore be pointed at a router, a
 * loopback service, or a plain-http address on the LAN. This object is that rule, stated once,
 * pure, so every fetcher can share it and a JVM suite can pin it down.
 *
 * Two modes, because the two callers genuinely differ:
 *
 *  * [Mode.PUBLIC] — anything a spoken or AI-planned step can reach. HTTPS to a public host, plus
 *    plain HTTP only to loopback (the `adb reverse` case the network security config allows).
 *    Loopback, private, link-local, CGNAT, multicast and `.local`/`.internal` names are refused.
 *  * [Mode.PRIVATE_ALLOWED] — a webhook in a routine the operator typed and saved themselves
 *    (home automation on the LAN is a legitimate target). HTTP or HTTPS to a public or RFC1918 or
 *    loopback host; link-local still refused, which keeps cloud metadata endpoints
 *    (169.254.169.254) out of reach, and CGNAT/reserved ranges refused.
 *
 * Redirects are *not* followed here: callers re-validate every hop through [isAllowed], exactly
 * as `WebRead` does, so a public page cannot bounce a fetch somewhere the first address would
 * have been refused.
 *
 * [isApiBaseAllowed] is the same rule for an operator-configured custom AI endpoint: https
 * anywhere, http only on loopback. `CoreLink` applies the identical rule to the PC core; this
 * keeps the custom provider from silently sending a Bearer key over a plaintext LAN address
 * (which Android's cleartext config would then refuse with an opaque error anyway).
 */
object UrlGuard {

    enum class Mode { PUBLIC, PRIVATE_ALLOWED }

    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]", "10.0.2.2")

    /** True when [url] may be fetched under [mode]. Anything unparseable is refused. */
    fun isAllowed(url: String, mode: Mode = Mode.PUBLIC): Boolean {
        val parsed = try {
            URL(url.trim())
        } catch (t: Throwable) {
            return false
        }
        val scheme = parsed.protocol.lowercase(Locale.US)
        val host = parsed.host.lowercase(Locale.US)
        if (host.isBlank()) return false

        return when (mode) {
            Mode.PUBLIC -> {
                if (scheme == "http") {
                    // The one plaintext exception: this device itself, over adb reverse.
                    host in LOOPBACK_HOSTS
                } else if (scheme == "https") {
                    !isLocalName(host) && !isRefusedIpv4(host) && !isIpv6Literal(host)
                } else {
                    false
                }
            }

            Mode.PRIVATE_ALLOWED -> {
                if (scheme != "http" && scheme != "https") {
                    false
                } else if (host in LOOPBACK_HOSTS) {
                    true // a webhook to a service on this phone is the operator's own choice
                } else {
                    !isRefusedIpv4(host, allowPrivate = true) && !isIpv6Literal(host)
                }
            }
        }
    }

    /** True when [raw] is a usable custom AI base URL: https, or http on loopback only. */
    fun isApiBaseAllowed(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val parsed = try {
            URL(trimmed)
        } catch (t: Throwable) {
            return false
        }
        val host = parsed.host.lowercase(Locale.US)
        if (host.isBlank()) return false
        return when (parsed.protocol.lowercase(Locale.US)) {
            "https" -> !isIpv6Literal(host)
            "http" -> host in LOOPBACK_HOSTS
            else -> false
        }
    }

    /**
     * Resolves a redirect [location] against the URL that produced it, or null when there is no
     * usable Location. Relative hops (`/next`, `//other-host/x`) resolve the way a browser would.
     * The result is *not* judged here — callers pass it through [isAllowed] for their mode before
     * following it, which is the whole point of manual hops.
     */
    fun resolveRedirect(from: String, location: String?): String? {
        val target = location?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        return try {
            val resolved = URL(URL(from.trim()), target)
            if (resolved.protocol.lowercase(Locale.US) in setOf("http", "https")) {
                resolved.toExternalForm()
            } else {
                null
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun isLocalName(host: String): Boolean =
        host == "localhost" ||
            host.endsWith(".localhost") ||
            host.endsWith(".local") ||
            host.endsWith(".internal") ||
            host.endsWith(".home.arpa") ||
            host.endsWith(".lan")

    private fun isIpv6Literal(host: String): Boolean =
        host.startsWith("[") || host.contains(":")

    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /**
     * True when [host] is an IPv4 literal in a range no fetch may touch. With [allowPrivate]
     * the RFC1918 ranges are permitted (LAN webhooks) but link-local, CGNAT, benchmarking,
     * documentation, multicast and reserved space stay refused. A non-literal host returns
     * false — DNS names are judged by the name rules above; resolving names here to check for
     * rebinding would need the network, which a pure guard must not touch.
     */
    private fun isRefusedIpv4(host: String, allowPrivate: Boolean = false): Boolean {
        val match = IPV4.find(host) ?: return false
        val parts = match.groupValues.drop(1).map { it.toIntOrNull() ?: return true }
        if (parts.any { it !in 0..255 }) return true
        val (a, b) = parts[0] to parts[1]
        return when {
            a == 127 || a == 0 -> true
            a == 169 && b == 254 -> true // link-local, incl. cloud metadata
            a == 100 && b in 64..127 -> true // CGNAT (100.64.0.0/10)
            a == 192 && b == 0 -> true // IETF special registry
            a == 198 && (b == 18 || b == 19) -> true // benchmarking
            a >= 224 -> true // multicast + reserved
            !allowPrivate && a == 10 -> true
            !allowPrivate && a == 192 && b == 168 -> true
            !allowPrivate && a == 172 && b in 16..31 -> true
            else -> false
        }
    }
}
