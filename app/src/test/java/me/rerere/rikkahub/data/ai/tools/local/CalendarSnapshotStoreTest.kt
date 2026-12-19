package me.rerere.rikkahub.data.ai.tools.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarSnapshotStoreTest {
    @Test
    fun `snapshots survive a new store instance`() {
        val storage = MemoryStorage()
        val snapshot = snapshot("s1", 1L, "Dentist", 1_000L)
        assertTrue(CalendarSnapshotStore(storage).save(snapshot))

        val reloaded = CalendarSnapshotStore(storage)
        val loaded = reloaded.find("s1")
        assertNotNull(loaded)
        assertEquals("Dentist", loaded!!.title)
        assertEquals(1L, loaded.eventId)
        assertEquals(1_000L, loaded.instanceStartMs)
        assertEquals("s1", reloaded.latest()?.snapshotId)
    }

    @Test
    fun `mark restored removes snapshot from latest but keeps it queryable`() {
        val storage = MemoryStorage()
        val store = CalendarSnapshotStore(storage)
        store.save(snapshot("s1", 1L, "Dentist", 1_000L))

        val marked = store.markRestored("s1", 42L)
        assertNotNull(marked)
        assertTrue(marked!!.restored)
        assertEquals(42L, marked.restoredEventId)
        assertNull(store.latest())
        assertTrue(store.find("s1")!!.restored)
    }

    @Test
    fun `failed write keeps previous snapshot value`() {
        val storage = MemoryStorage()
        val store = CalendarSnapshotStore(storage)
        assertTrue(store.save(snapshot("s1", 1L, "Dentist", 1_000L)))
        val before = storage.value

        storage.writeSucceeds = false
        assertFalse(store.save(snapshot("s2", 2L, "Meeting", 2_000L)))
        assertEquals(before, storage.value)
        assertNull(store.find("s2"))
        assertNotNull(store.find("s1"))
    }

    @Test
    fun `codec round trip preserves recurrence and exception fields`() {
        val original = snapshot(
            snapshotId = "s1",
            eventId = 1L,
            title = "Standup",
            instanceStartMs = 1_000L,
        ).copy(
            rrule = "FREQ=WEEKLY;BYDAY=MO",
            rdate = "20261221T090000Z",
            exdate = "20261228T090000Z",
            duration = "PT30M",
            eventTimezone = "Asia/Shanghai",
            originalId = 99L,
            originalInstanceTime = 1_000L,
            originalAllDay = false,
            strategy = CALENDAR_STRATEGY_CANCEL_EXCEPTION,
            parentEventId = 1L,
            exceptionEventId = 5L,
        )

        val encoded = CalendarSnapshotCodec.encode(listOf(original))
        val decoded = CalendarSnapshotCodec.decode(encoded).single()
        assertEquals("FREQ=WEEKLY;BYDAY=MO", decoded.rrule)
        assertEquals("20261228T090000Z", decoded.exdate)
        assertEquals("PT30M", decoded.duration)
        assertEquals(99L, decoded.originalId)
        assertEquals(CALENDAR_STRATEGY_CANCEL_EXCEPTION, decoded.strategy)
        assertEquals(5L, decoded.exceptionEventId)
        assertEquals(original, decoded)
    }

    private fun snapshot(
        snapshotId: String,
        eventId: Long,
        title: String,
        instanceStartMs: Long,
    ): CalendarEventSnapshot = CalendarEventSnapshot(
        snapshotId = snapshotId,
        createdAt = 10L,
        deletedAt = 20L,
        eventId = eventId,
        calendarId = 8L,
        calendarName = "Test",
        title = title,
        eventStartMs = instanceStartMs,
        eventEndMs = instanceStartMs + 60_000,
        instanceStartMs = instanceStartMs,
        instanceEndMs = instanceStartMs + 60_000,
        start = "start",
        end = "end",
    )

    private class MemoryStorage : CalendarSnapshotStorage {
        var value: String? = null
        var writeSucceeds: Boolean = true

        override fun read(): String? = value

        override fun write(value: String): Boolean {
            if (!writeSucceeds) return false
            this.value = value
            return true
        }
    }
}
