package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import java.util.UUID

internal interface CalendarSnapshotStorage {
    fun read(): String?
    fun write(value: String): Boolean
}

private class SharedPreferencesCalendarSnapshotStorage(
    context: Context,
) : CalendarSnapshotStorage {
    private val preferences = context.applicationContext.getSharedPreferences(
        CALENDAR_SNAPSHOT_PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    override fun read(): String? = preferences.getString(CALENDAR_SNAPSHOT_KEY, null)

    override fun write(value: String): Boolean =
        preferences.edit().putString(CALENDAR_SNAPSHOT_KEY, value).commit()
}

internal class CalendarSnapshotStore(
    private val storage: CalendarSnapshotStorage,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock: Any get() = GLOBAL_LOCK

    companion object {
        private const val MAX_SNAPSHOTS = 200
        // 同一进程内所有 store 共享一把锁，否则并发删除会各自读到旧列表并覆盖快照。
        private val GLOBAL_LOCK = Any()

        fun from(context: Context): CalendarSnapshotStore =
            CalendarSnapshotStore(SharedPreferencesCalendarSnapshotStorage(context))
    }

    fun snapshots(): List<CalendarEventSnapshot> = synchronized(lock) {
        loadUnlocked().sortedByDescending { it.createdAt }
    }

    fun activeSnapshots(): List<CalendarEventSnapshot> = synchronized(lock) {
        loadUnlocked()
            .filterNot { it.restored }
            .sortedByDescending { it.deletedAt ?: it.createdAt }
    }

    fun find(snapshotId: String): CalendarEventSnapshot? = synchronized(lock) {
        loadUnlocked().firstOrNull { it.snapshotId == snapshotId }
    }

    fun latest(): CalendarEventSnapshot? = activeSnapshots().firstOrNull()

    fun save(snapshot: CalendarEventSnapshot): Boolean = saveAll(listOf(snapshot))

    fun saveAll(snapshots: List<CalendarEventSnapshot>): Boolean = synchronized(lock) {
        if (snapshots.isEmpty()) return true
        val now = clock()
        val incoming = snapshots.map { snapshot ->
            snapshot.copy(
                snapshotId = snapshot.snapshotId.ifBlank { UUID.randomUUID().toString() },
                createdAt = snapshot.createdAt.takeIf { it > 0 } ?: now,
                deletedAt = snapshot.deletedAt ?: now,
            )
        }
        val existing = loadUnlocked()
            .filterNot { old -> incoming.any { it.snapshotId == old.snapshotId } }
        val merged = prune(existing + incoming)
        writeUnlocked(merged)
    }

    fun markRestored(
        snapshotId: String,
        restoredEventId: Long?,
    ): CalendarEventSnapshot? = synchronized(lock) {
        val current = loadUnlocked()
        val index = current.indexOfFirst { it.snapshotId == snapshotId }
        if (index < 0) return null
        val updated = current[index].copy(
            restored = true,
            restoredAt = clock(),
            restoredEventId = restoredEventId,
        )
        val next = current.toMutableList().apply { set(index, updated) }
        if (!writeUnlocked(prune(next))) return null
        updated
    }

    fun remove(snapshotIds: Collection<String>): Boolean = synchronized(lock) {
        if (snapshotIds.isEmpty()) return true
        val current = loadUnlocked()
        val next = current.filterNot { it.snapshotId in snapshotIds }
        if (next.size == current.size) return true
        writeUnlocked(next)
    }

    private fun loadUnlocked(): List<CalendarEventSnapshot> {
        val raw = storage.read() ?: return emptyList()
        return runCatching { CalendarSnapshotCodec.decode(raw) }.getOrDefault(emptyList())
    }

    private fun writeUnlocked(snapshots: List<CalendarEventSnapshot>): Boolean =
        runCatching {
            storage.write(CalendarSnapshotCodec.encode(snapshots))
        }.getOrDefault(false)

    private fun prune(snapshots: List<CalendarEventSnapshot>): List<CalendarEventSnapshot> {
        if (snapshots.size <= MAX_SNAPSHOTS) {
            return snapshots.sortedByDescending { it.createdAt }
        }
        val active = snapshots.filterNot { it.restored }
            .sortedByDescending { it.deletedAt ?: it.createdAt }
        val restored = snapshots.filter { it.restored }
            .sortedByDescending { it.restoredAt ?: it.createdAt }
        val kept = if (active.size >= MAX_SNAPSHOTS) {
            active.take(MAX_SNAPSHOTS)
        } else {
            active + restored.take(MAX_SNAPSHOTS - active.size)
        }
        return kept.sortedByDescending { it.createdAt }
    }
}

internal const val CALENDAR_SNAPSHOT_PREFS_NAME = "luzzy_calendar_snapshots"
internal const val CALENDAR_SNAPSHOT_KEY = "snapshots_v1"
