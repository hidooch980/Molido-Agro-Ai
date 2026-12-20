package com.molido.agroai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigTest {
    @Test fun acceptsValidEndpointsIncludingCleanHttpsPaths() {
        assertEquals("https://example.com", ServerConfig.normalize(" example.com/ "))
        assertEquals("https://example.com:8443", ServerConfig.normalize("https://example.com:8443"))
        assertEquals("http://localhost:8080", ServerConfig.normalize("http://localhost:8080"))
        assertEquals("http://127.0.0.1:8000", ServerConfig.normalize("http://127.0.0.1:8000"))
        assertEquals(
            "https://example.com/functions/v1/agro-api",
            ServerConfig.normalize("https://example.com/functions/v1/agro-api/"),
        )
        assertEquals(
            ServerConfig.DEFAULT_FREE_CLOUD_URL,
            ServerConfig.normalize(ServerConfig.DEFAULT_FREE_CLOUD_URL),
        )
    }

    @Test fun rejectsUnsafeOrMalformedEndpoints() {
        listOf(
            "",
            "http://example.com",
            "https://user:pass@example.com",
            "https://example.com#fragment",
            "https://example.com?query=1",
            "https://example.com/functions/v1/../admin",
            "https://example.com/..",
            "https://example.com/a/./b",
            "https://example.com/a//b",
            "https://example.com:65536",
            "https://example.com:0",
            "https://exa mple.com",
        ).forEach {
            assertNull(it, ServerConfig.normalize(it))
        }
    }

    @Test fun isAllowedBaseUrlMatchesNormalizeForWorkers() {
        assertTrue(ServerConfig.isAllowedBaseUrl("https://sync.example.com"))
        assertTrue(ServerConfig.isAllowedBaseUrl(ServerConfig.DEFAULT_FREE_CLOUD_URL))
        assertTrue(ServerConfig.isAllowedBaseUrl("http://127.0.0.1:8000"))
        assertTrue(ServerConfig.isAllowedBaseUrl("http://localhost:8080"))
        assertFalse(ServerConfig.isAllowedBaseUrl("http://sync.example.com"))
        assertFalse(ServerConfig.isAllowedBaseUrl(""))
    }

    @Test fun attachesSupabasePublishableKeyOnlyForSupabaseHosts() {
        assertTrue(ServerConfig.isSupabaseUrl(ServerConfig.DEFAULT_FREE_CLOUD_URL))
        assertEquals(
            mapOf("apikey" to ServerConfig.SUPABASE_PUBLISHABLE_KEY),
            ServerConfig.extraHeadersFor(ServerConfig.DEFAULT_FREE_CLOUD_URL),
        )

        assertFalse(ServerConfig.isSupabaseUrl("https://example.com"))
        assertFalse(ServerConfig.isSupabaseUrl("https://supabase.co.evil.example.com/v1"))
        assertTrue(ServerConfig.extraHeadersFor("https://example.com").isEmpty())
        assertTrue(ServerConfig.extraHeadersFor("https://supabase.co.evil.example.com/v1").isEmpty())
    }

    @Test fun defaultsToFreeSupabaseCloudWhenNothingSaved() {
        assertEquals(ServerConfig.DEFAULT_FREE_CLOUD_URL, ServerConfig.resolveBaseUrl("", ""))
        assertEquals(ServerConfig.DEFAULT_FREE_CLOUD_URL, ServerConfig.resolveBaseUrl("  ", " "))
        assertEquals("https://ci.example.com", ServerConfig.resolveBaseUrl("", "https://ci.example.com/"))
        assertEquals("https://saved.example.com", ServerConfig.resolveBaseUrl("https://saved.example.com", "https://ci.example.com"))
    }

    @Test fun joinsEndpointsWithoutDoubleSlashes() {
        assertEquals(
            "https://irjfjvautzutnhqvella.supabase.co/functions/v1/agro-api/v1/auth/login",
            ServerConfig.endpoint(ServerConfig.DEFAULT_FREE_CLOUD_URL + "/", "/v1/auth/login"),
        )
        assertEquals(
            "https://example.com/v1/sync/push",
            ServerConfig.endpoint("https://example.com", "v1/sync/push"),
        )
    }
}
