package com.molido.agroai.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncOutboxCoalescerTest {
    @Test fun enqueuesWhenNoPendingOperationExists() {
        assertEquals(SyncOutboxCoalescer.Action.ENQUEUE, SyncOutboxCoalescer.decide(null, "CREATE"))
        assertEquals(SyncOutboxCoalescer.Action.ENQUEUE, SyncOutboxCoalescer.decide(null, "UPDATE"))
        assertEquals(SyncOutboxCoalescer.Action.ENQUEUE, SyncOutboxCoalescer.decide(null, "DELETE"))
    }

    @Test fun createFollowedByUpdateKeepsCreate() {
        assertEquals(SyncOutboxCoalescer.Action.REPLACE_KEEP_CREATE, SyncOutboxCoalescer.decide("CREATE", "UPDATE"))
    }

    @Test fun createFollowedByDeleteCancelsPendingCreate() {
        assertEquals(SyncOutboxCoalescer.Action.CANCEL_PENDING, SyncOutboxCoalescer.decide("CREATE", "DELETE"))
    }

    @Test fun updateFollowedByUpdateOrDeleteReplacesPending() {
        assertEquals(SyncOutboxCoalescer.Action.REPLACE_WITH_INCOMING, SyncOutboxCoalescer.decide("UPDATE", "UPDATE"))
        assertEquals(SyncOutboxCoalescer.Action.REPLACE_WITH_INCOMING, SyncOutboxCoalescer.decide("UPDATE", "DELETE"))
    }

    @Test fun deleteFollowedByCreateBecomesUpdate() {
        assertEquals(SyncOutboxCoalescer.Action.REPLACE_WITH_UPDATE, SyncOutboxCoalescer.decide("DELETE", "CREATE"))
        assertEquals(SyncOutboxCoalescer.Action.NOOP, SyncOutboxCoalescer.decide("DELETE", "DELETE"))
    }
}
