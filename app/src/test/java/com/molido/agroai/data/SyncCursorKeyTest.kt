package com.molido.agroai.data

import org.junit.Assert.assertNotEquals
import org.junit.Test

class SyncCursorKeyTest {
    @Test fun cursorIsIsolatedByServerAndAccount() {
        assertNotEquals(syncCursorKey("https://a.example", "user"), syncCursorKey("https://b.example", "user"))
        assertNotEquals(syncCursorKey("https://a.example", "user"), syncCursorKey("https://a.example", "other"))
    }
}
