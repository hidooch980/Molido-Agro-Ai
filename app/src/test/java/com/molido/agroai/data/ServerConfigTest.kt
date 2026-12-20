package com.molido.agroai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigTest {
    @Test fun acceptsValidEndpoints() {
        assertEquals("https://example.com", ServerConfig.normalize(" example.com/ "))
        assertEquals("https://example.com:8443", ServerConfig.normalize("https://example.com:8443"))
        assertEquals("http://localhost:8080", ServerConfig.normalize("http://localhost:8080"))
        assertEquals("http://127.0.0.1:8000", ServerConfig.normalize("http://127.0.0.1:8000"))
    }

    @Test fun rejectsUnsafeOrMalformedEndpoints() {
        listOf("", "http://example.com", "https://user:pass@example.com",
            "https://example.com#fragment", "https://example.com?query=1",
            "https://example.com/path", "https://example.com:65536",
            "https://example.com:0", "https://exa mple.com").forEach {
            assertNull(it, ServerConfig.normalize(it))
        }
    }

    @Test fun isAllowedBaseUrlMatchesNormalizeForWorkers() {
        assertTrue(ServerConfig.isAllowedBaseUrl("https://sync.example.com"))
        assertTrue(ServerConfig.isAllowedBaseUrl("http://127.0.0.1:8000"))
        assertTrue(ServerConfig.isAllowedBaseUrl("http://localhost:8080"))
        assertFalse(ServerConfig.isAllowedBaseUrl("http://sync.example.com"))
        assertFalse(ServerConfig.isAllowedBaseUrl(""))
    }
}
