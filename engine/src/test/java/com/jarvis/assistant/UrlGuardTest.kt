package com.jarvis.assistant

import com.jarvis.assistant.data.Bodies
import com.jarvis.assistant.data.UrlGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * The address rule every fetcher shares: spoken/AI-reachable fetches stay public-https, and only
 * an operator-typed webhook may touch the LAN. These cases are the ones that used to differ by
 * caller: a download could be aimed at a router, and a redirect could bounce anywhere.
 */
class UrlGuardTest {

    @Test
    fun publicHttpsIsAllowed() {
        assertTrue(UrlGuard.isAllowed("https://example.com/file.zip"))
        assertTrue(UrlGuard.isAllowed("https://sub.example.co.uk/a?b=c"))
    }

    @Test
    fun publicModeRefusesPlaintextAndLocalTargets() {
        assertFalse(UrlGuard.isAllowed("http://example.com/file.zip"))
        assertFalse(UrlGuard.isAllowed("https://192.168.1.1/admin"))
        assertFalse(UrlGuard.isAllowed("https://10.0.0.5/x"))
        assertFalse(UrlGuard.isAllowed("https://172.16.0.9/x"))
        assertFalse(UrlGuard.isAllowed("https://127.0.0.1:11434/v1/models"))
        assertFalse(UrlGuard.isAllowed("https://localhost/x"))
        assertFalse(UrlGuard.isAllowed("https://router.local/x"))
        assertFalse(UrlGuard.isAllowed("https://nas.internal/x"))
        assertFalse(UrlGuard.isAllowed("https://169.254.169.254/latest/meta-data/"))
        assertFalse(UrlGuard.isAllowed("https://100.100.100.200/x"))
        assertFalse(UrlGuard.isAllowed("https://[::1]/x"))
        assertFalse(UrlGuard.isAllowed("file:///etc/hosts"))
        assertFalse(UrlGuard.isAllowed("not a url"))
        assertFalse(UrlGuard.isAllowed(""))
    }

    @Test
    fun publicModeAllowsLoopbackHttpForAdbReverse() {
        assertTrue(UrlGuard.isAllowed("http://127.0.0.1:11434/v1/models"))
        assertTrue(UrlGuard.isAllowed("http://localhost:8080/file"))
    }

    @Test
    fun privateModeAllowsTheLanButNotMetadata() {
        assertTrue(UrlGuard.isAllowed("http://192.168.1.50:8123/hook", UrlGuard.Mode.PRIVATE_ALLOWED))
        assertTrue(UrlGuard.isAllowed("https://10.0.0.5/hook", UrlGuard.Mode.PRIVATE_ALLOWED))
        assertTrue(UrlGuard.isAllowed("http://127.0.0.1:11434/v1", UrlGuard.Mode.PRIVATE_ALLOWED))
        assertFalse(UrlGuard.isAllowed("http://169.254.169.254/", UrlGuard.Mode.PRIVATE_ALLOWED))
        assertFalse(UrlGuard.isAllowed("http://100.64.0.1/", UrlGuard.Mode.PRIVATE_ALLOWED))
        assertFalse(UrlGuard.isAllowed("ftp://192.168.1.50/x", UrlGuard.Mode.PRIVATE_ALLOWED))
    }

    @Test
    fun apiBaseNeedsHttpsOrLoopback() {
        assertTrue(UrlGuard.isApiBaseAllowed("https://api.example.com/v1"))
        assertTrue(UrlGuard.isApiBaseAllowed("http://127.0.0.1:11434/v1"))
        assertFalse(UrlGuard.isApiBaseAllowed("http://192.168.1.50:1234/v1"))
        assertFalse(UrlGuard.isApiBaseAllowed("http://api.example.com/v1"))
        assertFalse(UrlGuard.isApiBaseAllowed(""))
        assertFalse(UrlGuard.isApiBaseAllowed("example.com/v1"))
    }

    @Test
    fun redirectsResolveAgainstTheOriginalUrl() {
        assertEquals(
            "https://example.com/next",
            UrlGuard.resolveRedirect("https://example.com/a/b", "/next"),
        )
        assertEquals(
            "https://cdn.example.com/x",
            UrlGuard.resolveRedirect("https://example.com/a", "//cdn.example.com/x"),
        )
        assertEquals(null, UrlGuard.resolveRedirect("https://example.com/a", null))
        assertEquals(null, UrlGuard.resolveRedirect("https://example.com/a", "  "))
        assertEquals(null, UrlGuard.resolveRedirect("https://example.com/a", "file:///etc/hosts"))
        // Resolved is not the same as allowed: judgement still happens at the call site.
        val bounced = UrlGuard.resolveRedirect("https://example.com/a", "https://192.168.1.1/admin")
        assertFalse(UrlGuard.isAllowed(bounced!!))
    }

    @Test
    fun boundedReadStopsAtTheCap() {
        val input = ByteArrayInputStream(ByteArray(100_000) { 'x'.code.toByte() })
        val read = Bodies.readBounded(input, 4096)
        assertEquals(4096, read.size)
        // The stream was not drained: whatever remains stays unread, which is the point — a
        // hostile endpoint costs the cap, not the heap.
        assertEquals(100_000 - 4096, input.available())
        assertEquals("abc", Bodies.readTextBounded(ByteArrayInputStream("abc".toByteArray()), 1024))
        assertEquals(0, Bodies.readBounded(ByteArrayInputStream(ByteArray(10)), 0).size)
    }
}
