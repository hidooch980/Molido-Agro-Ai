package com.molido.agroai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerConfigTest {
    @Test fun acceptsValidEndpoints() {
        assertEquals("https://example.com", ServerConfig.normalize(" example.com/ "))
        assertEquals("https://example.com:8443", ServerConfig.normalize("https://example.com:8443"))
        assertEquals("http://localhost:8080", ServerConfig.normalize("http://localhost:8080"))
    }

    @Test fun rejectsUnsafeOrMalformedEndpoints() {
        listOf("", "http://example.com", "https://user:pass@example.com",
            "https://example.com#fragment", "https://example.com?query=1",
            "https://example.com/path", "https://example.com:65536",
            "https://example.com:0", "https://exa mple.com").forEach {
            assertNull(it, ServerConfig.normalize(it))
        }
    }
}
