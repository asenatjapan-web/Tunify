package com.example.util

import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * Validates external URLs and local file paths to prevent unsafe schemes,
 * local-network/loopback access, and directory traversal.
 */
object UrlSecurityValidator {

    private val ALLOWED_SCHEMES = setOf("http", "https")

    private val BLOCKED_HOSTNAMES = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "metadata.google.internal",
        "metadata.goog",
        "169.254.169.254"
    )

    /**
     * Checks that a URL uses http/https and points to a public external host
     * (rejects file://, content://, javascript:, loopback, link-local, and RFC1918 private IPs).
     */
    fun isSafePublicHttpUrl(rawUrl: String?, resolveDns: Boolean = false): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val trimmed = rawUrl.trim()
        if (trimmed.length > 4096 || trimmed.any { it.code < 32 }) return false

        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return false
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        if (scheme !in ALLOWED_SCHEMES) return false

        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (host.isBlank()) return false
        if (host in BLOCKED_HOSTNAMES || host.endsWith(".local") || host.endsWith(".internal")) {
            return false
        }

        // Check numeric IP literals directly without DNS
        if (isBlockedIpLiteral(host)) return false

        // Optional DNS check when executing network calls on IO threads
        if (resolveDns) {
            try {
                val addresses = InetAddress.getAllByName(host)
                if (addresses.isEmpty()) return false
                for (addr in addresses) {
                    if (isRestrictedInetAddress(addr)) return false
                }
            } catch (_: Exception) {
                // Allow OkHttp to handle transient DNS errors cleanly without false-blocking
            }
        }
        return true
    }

    private fun isBlockedIpLiteral(host: String): Boolean {
        val cleanHost = host.removePrefix("[").removeSuffix("]")
        // IPv4 literal check
        val ipv4Parts = cleanHost.split(".")
        if (ipv4Parts.size == 4 && ipv4Parts.all { part -> part.toIntOrNull()?.let { it in 0..255 } == true }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            return when {
                a == 0 -> true
                a == 10 -> true // 10.0.0.0/8
                a == 127 -> true // 127.0.0.0/8 loopback
                a == 169 && b == 254 -> true // 169.254.0.0/16 link-local / cloud metadata
                a == 172 && b in 16..31 -> true // 172.16.0.0/12
                a == 192 && b == 168 -> true // 192.168.0.0/16
                a == 100 && b in 64..127 -> true // CGNAT 100.64.0.0/10
                a >= 224 -> true // multicast / reserved
                else -> false
            }
        }

        // IPv6 literal check
        if (cleanHost.contains(":")) {
            return try {
                val addr = InetAddress.getByName(cleanHost)
                isRestrictedInetAddress(addr)
            } catch (_: Exception) {
                true
            }
        }

        return false
    }

    private fun isRestrictedInetAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        if (addr is Inet4Address) {
            val bytes = addr.address
            val a = bytes[0].toInt() and 0xFF
            val b = bytes[1].toInt() and 0xFF
            if (a == 100 && b in 64..127) return true
            if (a == 169 && b == 254) return true
        } else if (addr is Inet6Address) {
            val firstByte = addr.address[0].toInt() and 0xFF
            // Unique local addresses fc00::/7
            if ((firstByte and 0xFE) == 0xFC) return true
        }
        return false
    }

    /**
     * Resolves a sanitized child file strictly confined inside [parentDir].
     */
    fun safeChildFile(parentDir: File, fileName: String): File {
        val cleanedName = fileName
            .replace("\u0000", "")
            .replace("..", "_")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .ifBlank { "audio_${System.currentTimeMillis()}" }

        val candidate = File(parentDir, cleanedName)
        val parentCanonical = parentDir.canonicalPath
        val candidateCanonical = candidate.canonicalPath
        require(candidateCanonical.startsWith(parentCanonical + File.separator)) {
            "Target path escapes permitted storage directory"
        }
        return candidate
    }
}
