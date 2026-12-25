package me.rerere.rikkahub.data.trpg.runtime

import kotlin.uuid.Uuid

data class TrpgTurnLease(
    val saveId: String,
    val turnId: String,
    val runEpoch: Int,
    val runnerId: String,
    val token: String,
    val expiresAtMonoMs: Long,
)

interface TrpgLeaseRegistry {
    fun claim(saveId: String, turnId: String, runEpoch: Int, runnerId: String): TrpgTurnLease?
    fun heartbeat(lease: TrpgTurnLease): Boolean
    fun isAlive(lease: TrpgTurnLease): Boolean
    fun requireAlive(lease: TrpgTurnLease)
    fun release(lease: TrpgTurnLease)
    fun revoke(turnId: String)
}

class InMemoryTrpgLeaseRegistry(
    private val time: TrpgTimeSource = SystemTrpgTimeSource,
    private val ttlMs: Long = TrpgRuntimeLimits.LEASE_TTL_MS,
    private val tokenFactory: () -> String = { Uuid.random().toString() },
) : TrpgLeaseRegistry {
    private val lock = Any()
    private val leases = mutableMapOf<String, TrpgTurnLease>()

    override fun claim(
        saveId: String,
        turnId: String,
        runEpoch: Int,
        runnerId: String,
    ): TrpgTurnLease? = synchronized(lock) {
        val existing = leases[turnId]
        if (existing != null && existing.expiresAtMonoMs > time.nowMonoMs()) {
            return@synchronized null
        }
        val lease = TrpgTurnLease(
            saveId = saveId,
            turnId = turnId,
            runEpoch = runEpoch,
            runnerId = runnerId,
            token = tokenFactory(),
            expiresAtMonoMs = time.nowMonoMs() + ttlMs,
        )
        leases[turnId] = lease
        lease
    }

    override fun heartbeat(lease: TrpgTurnLease): Boolean = synchronized(lock) {
        val current = leases[lease.turnId] ?: return@synchronized false
        if (current.token != lease.token || current.runEpoch != lease.runEpoch) return@synchronized false
        if (current.expiresAtMonoMs <= time.nowMonoMs()) {
            leases.remove(lease.turnId)
            return@synchronized false
        }
        leases[lease.turnId] = current.copy(expiresAtMonoMs = time.nowMonoMs() + ttlMs)
        true
    }

    override fun isAlive(lease: TrpgTurnLease): Boolean = synchronized(lock) {
        val current = leases[lease.turnId] ?: return@synchronized false
        current.token == lease.token &&
            current.runEpoch == lease.runEpoch &&
            current.expiresAtMonoMs > time.nowMonoMs()
    }

    override fun requireAlive(lease: TrpgTurnLease) {
        if (!isAlive(lease)) throw TrpgRuntimeException("LEASE_LOST")
    }

    override fun release(lease: TrpgTurnLease) {
        synchronized(lock) {
            val current = leases[lease.turnId] ?: return
            if (current.token == lease.token) leases.remove(lease.turnId)
        }
    }

    override fun revoke(turnId: String) {
        synchronized(lock) {
            leases.remove(turnId)
        }
    }
}
