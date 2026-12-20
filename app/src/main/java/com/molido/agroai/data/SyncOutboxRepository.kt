package com.molido.agroai.data

import android.content.Context
import androidx.room.withTransaction
import java.util.UUID

object SyncRetryPolicy {
    fun nextAttemptAt(nowEpochMillis: Long, attemptCount: Int): Long {
        require(attemptCount >= 0)
        val exponent = attemptCount.coerceAtMost(10)
        val delay = (30_000L * (1L shl exponent)).coerceAtMost(6L * 60L * 60L * 1000L)
        return if (nowEpochMillis > Long.MAX_VALUE - delay) Long.MAX_VALUE else nowEpochMillis + delay
    }
}

/**
 * Pure decision table for coalescing consecutive offline mutations on the same (entityType, entityId)
 * while an earlier operation is still PENDING. Prevents false server version conflicts caused by
 * multiple queued operations sharing the same baseVersion.
 */
object SyncOutboxCoalescer {
    enum class Action {
        ENQUEUE,
        REPLACE_KEEP_CREATE,
        REPLACE_WITH_INCOMING,
        REPLACE_WITH_UPDATE,
        CANCEL_PENDING,
        NOOP
    }

    fun decide(existingOperation: String?, incomingOperation: String): Action = when (existingOperation) {
        null -> Action.ENQUEUE
        "CREATE" -> when (incomingOperation) {
            "CREATE", "UPDATE" -> Action.REPLACE_KEEP_CREATE
            "DELETE" -> Action.CANCEL_PENDING
            else -> Action.ENQUEUE
        }
        "UPDATE" -> when (incomingOperation) {
            "CREATE", "UPDATE", "DELETE" -> Action.REPLACE_WITH_INCOMING
            else -> Action.ENQUEUE
        }
        "DELETE" -> when (incomingOperation) {
            "CREATE" -> Action.REPLACE_WITH_UPDATE
            "UPDATE" -> Action.REPLACE_WITH_INCOMING
            "DELETE" -> Action.NOOP
            else -> Action.ENQUEUE
        }
        else -> Action.ENQUEUE
    }
}

class SyncOutboxRepository(private val dao: SyncOperationDao) {
    suspend fun enqueue(
        context: Context,
        idempotencyKey: String,
        entityType: String,
        entityId: String,
        operation: String,
        payloadJson: String
    ): Boolean {
        require(idempotencyKey.isNotBlank() && idempotencyKey.length <= 200)
        require(entityType.isNotBlank() && entityId.isNotBlank())
        require(operation in setOf("CREATE", "UPDATE", "DELETE"))
        require(payloadJson.length <= 1_000_000)
        val now = System.currentTimeMillis()
        val row = SyncOperationEntity(
            id = UUID.randomUUID().toString(),
            idempotencyKey = idempotencyKey,
            entityType = entityType,
            entityId = entityId,
            operation = operation,
            payloadJson = SyncPayloadCipher.encrypt(context, payloadJson),
            createdAtEpochMillis = now,
            nextAttemptAtEpochMillis = now
        )
        val inserted = dao.enqueue(row) != -1L
        if (inserted) SyncScheduler.runNow(context)
        return inserted
    }

    suspend fun retry(id: String, attemptCount: Int, error: String, nowEpochMillis: Long = System.currentTimeMillis()) {
        val safeError = error.take(500)
        dao.scheduleRetry(id, safeError, SyncRetryPolicy.nextAttemptAt(nowEpochMillis, attemptCount))
    }
}

private suspend fun AgroDatabase.enqueueOrCoalesce(
    context: Context,
    entityType: String,
    entityId: String,
    operation: String,
    payloadJson: String,
    baseVersion: Int,
    defaultIdempotencyKey: String
) {
    val dao = syncOperationDao()
    val now = System.currentTimeMillis()
    val existing = dao.pendingForEntity(entityType, entityId)
    val encrypted by lazy { SyncPayloadCipher.encrypt(context, payloadJson) }
    when (SyncOutboxCoalescer.decide(existing?.operation, operation)) {
        SyncOutboxCoalescer.Action.ENQUEUE -> dao.enqueue(
            SyncOperationEntity(
                id = UUID.randomUUID().toString(),
                idempotencyKey = defaultIdempotencyKey,
                entityType = entityType,
                entityId = entityId,
                operation = operation,
                payloadJson = encrypted,
                createdAtEpochMillis = now,
                nextAttemptAtEpochMillis = now,
                baseVersion = baseVersion
            )
        )
        SyncOutboxCoalescer.Action.REPLACE_KEEP_CREATE -> dao.coalescePending(
            id = existing!!.id,
            operation = "CREATE",
            payloadJson = encrypted,
            idempotencyKey = "CREATE:$entityType:$entityId:${UUID.randomUUID()}",
            now = now
        )
        SyncOutboxCoalescer.Action.REPLACE_WITH_INCOMING -> dao.coalescePending(
            id = existing!!.id,
            operation = operation,
            payloadJson = encrypted,
            idempotencyKey = "$operation:$entityType:$entityId:${UUID.randomUUID()}",
            now = now
        )
        SyncOutboxCoalescer.Action.REPLACE_WITH_UPDATE -> dao.coalescePending(
            id = existing!!.id,
            operation = "UPDATE",
            payloadJson = encrypted,
            idempotencyKey = "UPDATE:$entityType:$entityId:${UUID.randomUUID()}",
            now = now
        )
        SyncOutboxCoalescer.Action.CANCEL_PENDING -> dao.deletePending(existing!!.id)
        SyncOutboxCoalescer.Action.NOOP -> Unit
    }
}

/**
 * Persists a local entity and its outbound CREATE event atomically.
 * The event remains local until a real authenticated sync transport is configured.
 */
suspend fun AgroDatabase.insertAndEnqueue(
    context: Context,
    entityType: String,
    entityId: String,
    payloadJson: String,
    insertLocal: suspend () -> Unit
) {
    require(entityType.matches(Regex("[a-z_]{1,40}")))
    require(entityId.isNotBlank() && entityId.length <= 200)
    require(payloadJson.length <= 1_000_000)
    withTransaction {
        insertLocal()
        enqueueOrCoalesce(
            context = context,
            entityType = entityType,
            entityId = entityId,
            operation = "CREATE",
            payloadJson = payloadJson,
            baseVersion = 0,
            defaultIdempotencyKey = "CREATE:$entityType:$entityId"
        )
    }
    SyncScheduler.runNow(context)
}

/** Update a local record and its outbound versioned operation atomically. */
suspend fun AgroDatabase.updateAndEnqueue(
    context: Context,
    entityType: String,
    entityId: String,
    payloadJson: String,
    updateLocal: suspend () -> Unit
) {
    require(entityType.matches(Regex("[a-z_]{1,40}")))
    require(entityId.isNotBlank() && payloadJson.length <= 1_000_000)
    withTransaction {
        updateLocal()
        val base = syncInboxDao().latest(entityType, entityId)?.serverVersion ?: 0
        enqueueOrCoalesce(
            context = context,
            entityType = entityType,
            entityId = entityId,
            operation = "UPDATE",
            payloadJson = payloadJson,
            baseVersion = base,
            defaultIdempotencyKey = "UPDATE:$entityType:$entityId:${UUID.randomUUID()}"
        )
    }
    SyncScheduler.runNow(context)
}

/** Delete locally while preserving a versioned server tombstone in the outbox. */
suspend fun AgroDatabase.deleteAndEnqueue(
    context: Context,
    entityType: String,
    entityId: String,
    deleteLocal: suspend () -> Unit
) {
    require(entityType.matches(Regex("[a-z_]{1,40}")) && entityId.isNotBlank())
    withTransaction {
        val base = syncInboxDao().latest(entityType, entityId)?.serverVersion ?: 0
        deleteLocal()
        enqueueOrCoalesce(
            context = context,
            entityType = entityType,
            entityId = entityId,
            operation = "DELETE",
            payloadJson = "{}",
            baseVersion = base,
            defaultIdempotencyKey = "DELETE:$entityType:$entityId:${UUID.randomUUID()}"
        )
    }
    SyncScheduler.runNow(context)
}
