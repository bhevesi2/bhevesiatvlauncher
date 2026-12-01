package hu.otthon.launcher.core

/**
 * Whether [url] is on the same server as [base]: the same scheme, host and port, compared as
 * parts, not as text ("http://ha:8123@elsewhere/" starts like "http://ha:8123" but is elsewhere).
 */
fun sameOrigin(url: String, base: String): Boolean = try {
    val a = java.net.URI(url)
    val b = java.net.URI(base)
    fun port(u: java.net.URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
    a.scheme.equals(b.scheme, true) && a.rawUserInfo == null && a.host != null &&
        a.host.equals(b.host, true) && port(a) == port(b)
} catch (e: Exception) { false }
