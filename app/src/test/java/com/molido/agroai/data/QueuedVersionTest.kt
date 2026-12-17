package com.molido.agroai.data

import org.junit.Assert.assertEquals
import org.junit.Test

class QueuedVersionTest {
    @Test fun queuedEditsAdvanceTheirPredecessorVersion() {
        assertEquals(0, nextQueuedBaseVersion(0, null))
        assertEquals(1, nextQueuedBaseVersion(0, 0))
        assertEquals(2, nextQueuedBaseVersion(0, 1))
        assertEquals(9, nextQueuedBaseVersion(9, 2))
    }
}
