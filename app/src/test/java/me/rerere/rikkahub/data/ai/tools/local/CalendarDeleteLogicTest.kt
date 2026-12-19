package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class CalendarDeleteLogicTest {
    @Test
    fun `query match requires exactly one exact title match`() {
        val unique = CalendarQueryCandidate(
            eventId = 11,
            title = "Team Sync",
            startMs = 1_000,
            endMs = 2_000,
            allDay = false,
        )
        val match = matchCalendarQueryCandidates(listOf(unique), "  team sync ")
        assertTrue(match is CalendarQueryMatch.Unique)
        assertEquals(11, (match as CalendarQueryMatch.Unique).candidate.eventId)

        val ambiguous = matchCalendarQueryCandidates(
            candidates = listOf(
                unique,
                unique.copy(startMs = 3_000),
            ),
            query = "Team Sync",
        )
        assertTrue(ambiguous is CalendarQueryMatch.Ambiguous)
        assertEquals(2, (ambiguous as CalendarQueryMatch.Ambiguous).candidates.size)

        val fuzzy = matchCalendarQueryCandidates(
            candidates = listOf(unique.copy(title = "Team Sync Planning")),
            query = "Team Sync",
        )
        assertTrue(fuzzy is CalendarQueryMatch.FuzzySingle)
        assertEquals("Team Sync Planning", (fuzzy as CalendarQueryMatch.FuzzySingle).candidate.title)

        assertTrue(matchCalendarQueryCandidates(emptyList(), "Team Sync") is CalendarQueryMatch.NotFound)
    }

    @Test
    fun `optimistic validation rejects changed title start and expected mismatches`() {
        val snapshot = snapshot(
            title = "Dentist",
            instanceStartMs = 1_000L,
            allDay = false,
        )

        assertEquals(
            "EVENT_CHANGED",
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Dentist (moved)",
                liveInstanceStartMs = 1_000L,
                liveAllDay = false,
                expectedTitle = null,
                expectedStart = null,
            )?.code,
        )
        assertEquals(
            "EVENT_CHANGED",
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Dentist",
                liveInstanceStartMs = 2_000L,
                liveAllDay = false,
                expectedTitle = null,
                expectedStart = null,
            )?.code,
        )
        assertEquals(
            "EXPECTED_TITLE_MISMATCH",
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Dentist",
                liveInstanceStartMs = 1_000L,
                liveAllDay = false,
                expectedTitle = "Other",
                expectedStart = null,
            )?.code,
        )
        assertEquals(
            "EXPECTED_START_MISMATCH",
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Dentist",
                liveInstanceStartMs = 1_000L,
                liveAllDay = false,
                expectedTitle = null,
                expectedStart = CalendarExpectedStart.AtInstant(2_000L),
            )?.code,
        )
        assertNull(
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Dentist",
                liveInstanceStartMs = 1_000L,
                liveAllDay = false,
                expectedTitle = "Dentist",
                expectedStart = CalendarExpectedStart.AtInstant(1_000L),
            ),
        )
    }

    @Test
    fun `all day expected start uses the calendar date`() {
        val start = LocalDate.of(2026, 12, 19)
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val snapshot = snapshot(
            title = "Holiday",
            instanceStartMs = start,
            allDay = true,
        )

        assertNull(
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Holiday",
                liveInstanceStartMs = start,
                liveAllDay = true,
                expectedTitle = null,
                expectedStart = CalendarExpectedStart.OnDate(LocalDate.of(2026, 12, 19)),
            ),
        )
        assertEquals(
            "EXPECTED_START_MISMATCH",
            validateCalendarDeleteTarget(
                snapshot = snapshot,
                liveTitle = "Holiday",
                liveInstanceStartMs = start,
                liveAllDay = true,
                expectedTitle = null,
                expectedStart = CalendarExpectedStart.OnDate(LocalDate.of(2026, 12, 20)),
            )?.code,
        )
    }

    @Test
    fun `exdate append remove and duplicate detection`() {
        val existing = "20261219T000000Z"
        val token = "20261220T000000Z"
        val appended = CalendarExDate.append(existing, token)
        assertEquals("$existing,$token", appended)
        assertEquals(existing, CalendarExDate.remove(appended, token))
        assertNull(CalendarExDate.append(existing, existing.lowercase()))
        assertTrue(CalendarExDate.contains(appended, token))
        assertFalse(CalendarExDate.contains(existing, token))
    }

    @Test
    fun `deletion tombstone hides only the matching occurrence`() {
        val tombstone = snapshot(
            eventId = 7,
            title = "Standup",
            instanceStartMs = 1_000L,
            allDay = false,
            strategy = CALENDAR_STRATEGY_CANCEL_EXCEPTION,
            parentEventId = 7L,
        )
        assertTrue(tombstone.shouldHideCalendarInstance(7, 1_000L))
        assertFalse(tombstone.shouldHideCalendarInstance(7, 2_000L))
        assertFalse(tombstone.shouldHideCalendarInstance(8, 1_000L))
        assertFalse(tombstone.copy(restored = true).shouldHideCalendarInstance(7, 1_000L))
    }

    @Test
    fun `delete arguments accept event id array and reject query without range`() {
        val ok = parseCalendarDeleteArguments(
            buildJsonObject {
                put("event_id", buildJsonArray {
                    add(JsonPrimitive("101"))
                    add(JsonPrimitive(202))
                })
                put("scope", "all")
                put("dry_run", true)
            }
        )
        assertTrue(ok is CalendarParseResult.Success)
        val args = (ok as CalendarParseResult.Success).value as CalendarDeleteArguments
        assertEquals(listOf(101L, 202L), args.eventIds)
        assertEquals(CalendarDeleteScope.ALL, args.scope)
        assertTrue(args.dryRun)

        val missingRange = parseCalendarDeleteArguments(
            buildJsonObject {
                put("query", "Team Sync")
                put("begin", "2026-12-19")
            }
        )
        assertTrue(missingRange is CalendarParseResult.Failure)
        assertEquals("TIME_RANGE_REQUIRED", (missingRange as CalendarParseResult.Failure).code)
    }

    @Test
    fun `restore arguments support ids inline snapshots and latest`() {
        val snapshotJson = Json.parseToJsonElement(
            """{"snapshot_id":"s1","event_id":7,"instance_start_ms":1000}"""
        ).jsonObject
        val result = parseCalendarRestoreArguments(
            buildJsonObject {
                put("snapshot_id", "s2")
                put("snapshot", snapshotJson)
                put("latest", true)
            }
        )
        assertTrue(result is CalendarParseResult.Success)
        val args = (result as CalendarParseResult.Success).value as CalendarRestoreArguments
        assertEquals(listOf("s2"), args.snapshotIds)
        assertEquals(1, args.inlineSnapshots.size)
        assertEquals(true, args.latest)
    }

    private fun snapshot(
        eventId: Long = 1L,
        title: String,
        instanceStartMs: Long,
        allDay: Boolean,
        strategy: String = CALENDAR_STRATEGY_DELETE_EVENT,
        parentEventId: Long? = null,
    ): CalendarEventSnapshot = CalendarEventSnapshot(
        snapshotId = "snapshot-$eventId-$instanceStartMs",
        eventId = eventId,
        calendarId = 9L,
        calendarName = "Test",
        title = title,
        allDay = allDay,
        eventStartMs = instanceStartMs,
        eventEndMs = instanceStartMs + 3_600_000,
        instanceStartMs = instanceStartMs,
        instanceEndMs = instanceStartMs + 3_600_000,
        start = "test-start",
        end = "test-end",
        strategy = strategy,
        parentEventId = parentEventId,
        excludedInstanceStartMs = parentEventId?.let { instanceStartMs },
    )
}
