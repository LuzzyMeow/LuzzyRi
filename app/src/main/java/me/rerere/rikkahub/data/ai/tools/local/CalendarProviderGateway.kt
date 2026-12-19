package me.rerere.rikkahub.data.ai.tools.local

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract
import java.time.ZoneId

internal class CalendarProviderGateway(
    private val context: Context,
) {
    private val resolver get() = context.contentResolver

    fun readEvent(eventId: Long): CalendarEventRecord? {
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            EVENT_PROJECTION,
            "${CalendarContract.Events._ID} = ?",
            arrayOf(eventId.toString()),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            return cursor.toEventRecord()
        }
        return null
    }

    fun readCalendar(calendarId: Long): CalendarRecord? {
        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            CALENDAR_PROJECTION,
            "${CalendarContract.Calendars._ID} = ?",
            arrayOf(calendarId.toString()),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            return cursor.toCalendarRecord()
        }
        return null
    }

    fun findWritableCalendar(): CalendarRecord? {
        resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            CALENDAR_PROJECTION,
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND " +
                "${CalendarContract.Calendars.SYNC_EVENTS} = 1",
            arrayOf(CALENDAR_MIN_WRITABLE_ACCESS_LEVEL.toString()),
            "${CalendarContract.Calendars.IS_PRIMARY} DESC, " +
                "${CalendarContract.Calendars.VISIBLE} DESC, ${CalendarContract.Calendars._ID} ASC",
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            return cursor.toCalendarRecord()
        }
        return null
    }

    fun queryInstances(
        beginMs: Long,
        endMs: Long,
        eventId: Long? = null,
        limit: Int = CALENDAR_QUERY_CANDIDATE_LIMIT,
    ): List<CalendarQueryCandidate> = queryInstancesWithMeta(beginMs, endMs, eventId, limit).first

    /** 返回候选与是否被 limit 截断；范围删除必须据此拒绝，避免把截断后的唯一命中当成全量。 */
    fun queryInstancesWithMeta(
        beginMs: Long,
        endMs: Long,
        eventId: Long? = null,
        limit: Int = CALENDAR_QUERY_CANDIDATE_LIMIT,
    ): Pair<List<CalendarQueryCandidate>, Boolean> {
        if (beginMs >= endMs) return emptyList<CalendarQueryCandidate>() to false
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(beginMs.toString())
            .appendPath(endMs.toString())
            .build()
        val selection = eventId?.let { "${CalendarContract.Instances.EVENT_ID} = ?" }
        val selectionArgs = eventId?.let { arrayOf(it.toString()) }
        val result = mutableListOf<CalendarQueryCandidate>()
        var truncated = false
        resolver.query(
            uri,
            INSTANCE_PROJECTION,
            selection,
            selectionArgs,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (result.size >= limit) {
                    truncated = true
                    break
                }
                result += CalendarQueryCandidate(
                    eventId = cursor.getLong(0),
                    title = cursor.getString(1).orEmpty(),
                    startMs = cursor.getLong(2),
                    endMs = cursor.getLong(3),
                    allDay = cursor.getInt(4) == 1,
                    calendarName = cursor.getString(5).orEmpty(),
                )
            }
        }
        return result to truncated
    }

    fun deleteEvent(eventId: Long): Int =
        resolver.delete(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            null,
            null,
        )

    fun updateEventStatus(eventId: Long, status: Int): Int =
        resolver.update(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            ContentValues().apply {
                put(CalendarContract.Events.STATUS, status)
            },
            null,
            null,
        )

    fun updateExdate(eventId: Long, exdate: String): Int =
        resolver.update(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            ContentValues().apply {
                put(CalendarContract.Events.EXDATE, exdate)
            },
            null,
            null,
        )

    fun insertCanceledException(
        original: CalendarEventRecord,
        instanceStartMs: Long,
        instanceEndMs: Long,
    ): Long? {
        val exceptionValues = ContentValues().apply {
            put(CalendarContract.Events.ORIGINAL_ID, original.eventId)
            put(CalendarContract.Events.ORIGINAL_INSTANCE_TIME, instanceStartMs)
            put(CalendarContract.Events.ORIGINAL_ALL_DAY, if (original.allDay) 1 else 0)
            put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CANCELED)
        }
        val exceptionUri = ContentUris.withAppendedId(
            CalendarContract.Events.CONTENT_EXCEPTION_URI,
            original.eventId,
        )
        val inserted = runCatching { resolver.insert(exceptionUri, exceptionValues) }.getOrNull()
        if (inserted != null) return ContentUris.parseId(inserted)

        val fallbackValues = ContentValues(exceptionValues).apply {
            put(CalendarContract.Events.CALENDAR_ID, original.calendarId)
            put(CalendarContract.Events.TITLE, original.title)
            put(CalendarContract.Events.DTSTART, instanceStartMs)
            put(CalendarContract.Events.DTEND, instanceEndMs)
            put(CalendarContract.Events.ALL_DAY, if (original.allDay) 1 else 0)
            put(
                CalendarContract.Events.EVENT_TIMEZONE,
                original.eventTimezone.ifBlank {
                    if (original.allDay) "UTC" else ZoneId.systemDefault().id
                },
            )
        }
        val fallback = runCatching {
            resolver.insert(CalendarContract.Events.CONTENT_URI, fallbackValues)
        }.getOrNull()
        return fallback?.let(ContentUris::parseId)
    }

    fun deleteException(originalEventId: Long, exceptionEventId: Long): Int {
        val exceptionUri = CalendarContract.Events.CONTENT_EXCEPTION_URI.buildUpon()
            .appendPath(originalEventId.toString())
            .appendPath(exceptionEventId.toString())
            .build()
        val deleted = runCatching { resolver.delete(exceptionUri, null, null) }.getOrDefault(0)
        if (deleted > 0) return deleted
        return runCatching {
            resolver.delete(
                ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, exceptionEventId),
                null,
                null,
            )
        }.getOrDefault(0)
    }

    fun findCanceledException(
        originalEventId: Long,
        instanceStartMs: Long,
    ): CalendarEventRecord? {
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            EVENT_PROJECTION,
            "${CalendarContract.Events.ORIGINAL_ID} = ? AND " +
                "${CalendarContract.Events.ORIGINAL_INSTANCE_TIME} = ? AND " +
                "${CalendarContract.Events.STATUS} = ?",
            arrayOf(
                originalEventId.toString(),
                instanceStartMs.toString(),
                CalendarContract.Events.STATUS_CANCELED.toString(),
            ),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            return cursor.toEventRecord()
        }
        return null
    }

    fun insertSnapshotEvent(
        snapshot: CalendarEventSnapshot,
        calendarId: Long,
    ): Long? {
        val recurring = snapshot.rrule.isNotBlank() || snapshot.rdate.isNotBlank()
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, snapshot.title)
            put(CalendarContract.Events.DESCRIPTION, snapshot.description)
            put(CalendarContract.Events.EVENT_LOCATION, snapshot.location)
            put(CalendarContract.Events.DTSTART, snapshot.eventStartMs)
            if (recurring) {
                val duration = snapshot.duration.takeIf { it.isNotBlank() }
                    ?: calendarDurationFor(snapshot)
                if (!duration.isNullOrBlank()) {
                    put(CalendarContract.Events.DURATION, duration)
                } else {
                    put(CalendarContract.Events.DTEND, snapshot.eventEndMs)
                }
            } else {
                put(CalendarContract.Events.DTEND, snapshot.eventEndMs)
            }
            put(CalendarContract.Events.ALL_DAY, if (snapshot.allDay) 1 else 0)
            put(
                CalendarContract.Events.EVENT_TIMEZONE,
                snapshot.eventTimezone.ifBlank {
                    if (snapshot.allDay) "UTC" else ZoneId.systemDefault().id
                },
            )
            snapshot.eventEndTimezone
                ?.takeIf { it.isNotBlank() }
                ?.let { put(CalendarContract.Events.EVENT_END_TIMEZONE, it) }
            snapshot.rrule.takeIf { it.isNotBlank() }
                ?.let { put(CalendarContract.Events.RRULE, it) }
            snapshot.rdate.takeIf { it.isNotBlank() }
                ?.let { put(CalendarContract.Events.RDATE, it) }
            snapshot.exdate.takeIf { it.isNotBlank() }
                ?.let { put(CalendarContract.Events.EXDATE, it) }
            snapshot.exrule.takeIf { it.isNotBlank() }
                ?.let { put(CalendarContract.Events.EXRULE, it) }
            put(CalendarContract.Events.STATUS, snapshot.status ?: CalendarContract.Events.STATUS_CONFIRMED)
            snapshot.availability?.let { put(CalendarContract.Events.AVAILABILITY, it) }
        }
        val uri = runCatching {
            resolver.insert(CalendarContract.Events.CONTENT_URI, values)
        }.getOrNull() ?: return null
        return ContentUris.parseId(uri)
    }

    fun hasInstance(
        eventId: Long,
        instanceStartMs: Long,
        allDay: Boolean,
    ): Boolean {
        val radius = if (allDay) 2L * 24 * 60 * 60 * 1000 else 2L * 60 * 60 * 1000
        return queryInstances(
            beginMs = instanceStartMs - radius,
            endMs = instanceStartMs + radius,
            eventId = eventId,
            limit = 64,
        ).any { calendarMomentEquals(it.startMs, instanceStartMs, allDay) }
    }

    private fun calendarDurationFor(snapshot: CalendarEventSnapshot): String? {
        val millis = snapshot.eventEndMs - snapshot.eventStartMs
        if (millis <= 0) return null
        if (snapshot.allDay) {
            val days = ((millis + 86_399_999L) / 86_400_000L).coerceAtLeast(1L)
            return "P${days}D"
        }
        val seconds = (millis / 1000L).coerceAtLeast(1L)
        return "PT${seconds}S"
    }

    private fun Cursor.toEventRecord(): CalendarEventRecord = CalendarEventRecord(
        eventId = getLong(0),
        calendarId = getLong(1),
        title = getString(2).orEmpty(),
        description = getString(3).orEmpty(),
        location = getString(4).orEmpty(),
        startMs = getLong(5),
        endMs = if (isNull(6)) 0L else getLong(6),
        allDay = getInt(7) == 1,
        eventTimezone = getString(8).orEmpty(),
        eventEndTimezone = getString(9),
        duration = getString(10).orEmpty(),
        rrule = getString(11).orEmpty(),
        rdate = getString(12).orEmpty(),
        exdate = getString(13).orEmpty(),
        exrule = getString(14).orEmpty(),
        originalId = if (isNull(15)) null else getLong(15),
        originalInstanceTime = if (isNull(16)) null else getLong(16),
        originalAllDay = if (isNull(17)) null else getInt(17) == 1,
        status = if (isNull(18)) null else getInt(18),
        availability = if (isNull(19)) null else getInt(19),
        hasAlarm = getInt(20) == 1,
    )

    private fun Cursor.toCalendarRecord(): CalendarRecord = CalendarRecord(
        id = getLong(0),
        displayName = getString(1).orEmpty(),
        accountName = getString(2).orEmpty(),
        accountType = getString(3).orEmpty(),
        accessLevel = getInt(4),
        syncEvents = getInt(5),
        visible = getInt(6),
        isPrimary = getInt(7) == 1,
        timezone = getString(8),
    )

    private companion object {
        val EVENT_PROJECTION = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.EVENT_TIMEZONE,
            CalendarContract.Events.EVENT_END_TIMEZONE,
            CalendarContract.Events.DURATION,
            CalendarContract.Events.RRULE,
            CalendarContract.Events.RDATE,
            CalendarContract.Events.EXDATE,
            CalendarContract.Events.EXRULE,
            CalendarContract.Events.ORIGINAL_ID,
            CalendarContract.Events.ORIGINAL_INSTANCE_TIME,
            CalendarContract.Events.ORIGINAL_ALL_DAY,
            CalendarContract.Events.STATUS,
            CalendarContract.Events.AVAILABILITY,
            CalendarContract.Events.HAS_ALARM,
        )

        val CALENDAR_PROJECTION = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.SYNC_EVENTS,
            CalendarContract.Calendars.VISIBLE,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_TIME_ZONE,
        )

        val INSTANCE_PROJECTION = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        )
    }
}
