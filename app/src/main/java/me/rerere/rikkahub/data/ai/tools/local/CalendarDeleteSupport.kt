package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val CALENDAR_DELETE_TOOL_NAME = "calendar_delete"
internal const val CALENDAR_RESTORE_TOOL_NAME = "calendar_restore"
internal const val CALENDAR_DELETE_DISPLAY_NAME_ZH = "日历 · 删除日程"
internal const val CALENDAR_RESTORE_DISPLAY_NAME_ZH = "日历 · 恢复日程"

internal const val CALENDAR_DELETE_MAX_BATCH = 50
internal const val CALENDAR_RESTORE_MAX_BATCH = 50
internal const val CALENDAR_QUERY_CANDIDATE_LIMIT = 500
internal const val CALENDAR_MIN_WRITABLE_ACCESS_LEVEL = 500

internal const val CALENDAR_STRATEGY_DELETE_EVENT = "delete_event"
internal const val CALENDAR_STRATEGY_CANCEL_EXCEPTION = "cancel_exception"
internal const val CALENDAR_STRATEGY_CANCEL_EXCEPTION_ROW = "cancel_exception_row"
internal const val CALENDAR_STRATEGY_EXDATE = "exdate"

internal val CalendarSnapshotJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal enum class CalendarDeleteScope(val wire: String) {
    SINGLE("single"),
    ALL("all"),
    ;

    companion object {
        fun fromWire(value: String?): CalendarDeleteScope? {
            val normalized = value?.trim()?.lowercase(Locale.ROOT)
            if (normalized.isNullOrEmpty()) return SINGLE
            return entries.firstOrNull { it.wire == normalized }
        }
    }
}

internal data class CalendarDeleteArguments(
    val eventIds: List<Long>?,
    val beginRaw: String?,
    val endRaw: String?,
    val query: String?,
    val scope: CalendarDeleteScope,
    val dryRun: Boolean,
    val expectedTitle: String?,
    val expectedStartRaw: String?,
)

internal data class CalendarRestoreArguments(
    val snapshotIds: List<String>,
    val inlineSnapshots: List<JsonElement>,
    val latest: Boolean?,
)

internal sealed interface CalendarParseResult<out T> {
    data class Success<T>(val value: T) : CalendarParseResult<T>
    data class Failure(val code: String, val message: String) : CalendarParseResult<Nothing>
}

@Serializable
internal data class CalendarEventSnapshot(
    @SerialName("snapshot_id")
    val snapshotId: String = "",
    @SerialName("created_at")
    val createdAt: Long = 0L,
    @SerialName("deleted_at")
    val deletedAt: Long? = null,
    @SerialName("event_id")
    val eventId: Long = 0L,
    @SerialName("calendar_id")
    val calendarId: Long = 0L,
    @SerialName("calendar_name")
    val calendarName: String = "",
    @SerialName("account_name")
    val accountName: String = "",
    @SerialName("account_type")
    val accountType: String = "",
    @SerialName("title")
    val title: String = "",
    @SerialName("description")
    val description: String = "",
    @SerialName("location")
    val location: String = "",
    @SerialName("all_day")
    val allDay: Boolean = false,
    @SerialName("event_start_ms")
    val eventStartMs: Long = 0L,
    @SerialName("event_end_ms")
    val eventEndMs: Long = 0L,
    @SerialName("instance_start_ms")
    val instanceStartMs: Long = 0L,
    @SerialName("instance_end_ms")
    val instanceEndMs: Long = 0L,
    @SerialName("start")
    val start: String = "",
    @SerialName("end")
    val end: String = "",
    @SerialName("duration")
    val duration: String = "",
    @SerialName("event_timezone")
    val eventTimezone: String = "",
    @SerialName("event_end_timezone")
    val eventEndTimezone: String? = null,
    @SerialName("rrule")
    val rrule: String = "",
    @SerialName("rdate")
    val rdate: String = "",
    @SerialName("exdate")
    val exdate: String = "",
    @SerialName("exrule")
    val exrule: String = "",
    @SerialName("original_id")
    val originalId: Long? = null,
    @SerialName("original_instance_time")
    val originalInstanceTime: Long? = null,
    @SerialName("original_all_day")
    val originalAllDay: Boolean? = null,
    @SerialName("status")
    val status: Int? = null,
    @SerialName("availability")
    val availability: Int? = null,
    @SerialName("has_alarm")
    val hasAlarm: Boolean = false,
    @SerialName("scope")
    val scope: String = CalendarDeleteScope.SINGLE.wire,
    @SerialName("strategy")
    val strategy: String = CALENDAR_STRATEGY_DELETE_EVENT,
    @SerialName("parent_event_id")
    val parentEventId: Long? = null,
    @SerialName("excluded_instance_start_ms")
    val excludedInstanceStartMs: Long? = null,
    @SerialName("original_exdate")
    val originalExdate: String? = null,
    @SerialName("appended_exdate")
    val appendedExdate: String? = null,
    @SerialName("exception_event_id")
    val exceptionEventId: Long? = null,
    @SerialName("restored")
    val restored: Boolean = false,
    @SerialName("restored_at")
    val restoredAt: Long? = null,
    @SerialName("restored_event_id")
    val restoredEventId: Long? = null,
)

internal data class CalendarEventRecord(
    val eventId: Long,
    val calendarId: Long,
    val title: String,
    val description: String,
    val location: String,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val eventTimezone: String,
    val eventEndTimezone: String?,
    val duration: String,
    val rrule: String,
    val rdate: String,
    val exdate: String,
    val exrule: String,
    val originalId: Long?,
    val originalInstanceTime: Long?,
    val originalAllDay: Boolean?,
    val status: Int?,
    val availability: Int?,
    val hasAlarm: Boolean,
) {
    val isRecurring: Boolean
        get() = rrule.isNotBlank() || rdate.isNotBlank()
}

internal data class CalendarRecord(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val accessLevel: Int,
    val syncEvents: Int,
    val visible: Int,
    val isPrimary: Boolean,
    val timezone: String?,
) {
    val isWritable: Boolean
        get() = accessLevel >= CALENDAR_MIN_WRITABLE_ACCESS_LEVEL && syncEvents == 1
}

internal data class CalendarQueryCandidate(
    val eventId: Long,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
    val calendarName: String = "",
)

internal sealed interface CalendarQueryMatch {
    data class Unique(val candidate: CalendarQueryCandidate) : CalendarQueryMatch
    data class Ambiguous(val candidates: List<CalendarQueryCandidate>) : CalendarQueryMatch
    data class FuzzySingle(val candidate: CalendarQueryCandidate) : CalendarQueryMatch
    data object NotFound : CalendarQueryMatch
}

internal data class CalendarValidationIssue(
    val code: String,
    val message: String,
)

internal sealed interface CalendarExpectedStart {
    data class AtInstant(val epochMs: Long) : CalendarExpectedStart
    data class OnDate(val date: LocalDate) : CalendarExpectedStart
}

internal object CalendarSnapshotCodec {
    fun encode(snapshots: List<CalendarEventSnapshot>): String =
        CalendarSnapshotJson.encodeToString(snapshots)

    fun decode(raw: String): List<CalendarEventSnapshot> =
        CalendarSnapshotJson.decodeFromString(raw)

    fun decodeOne(element: JsonElement): CalendarEventSnapshot =
        CalendarSnapshotJson.decodeFromJsonElement(element)

    fun toJson(snapshot: CalendarEventSnapshot): JsonElement =
        CalendarSnapshotJson.encodeToJsonElement(snapshot)
}

internal fun parseCalendarDeleteArguments(
    params: JsonObject,
): CalendarParseResult<CalendarDeleteArguments> {
    val eventIdsResult = parseCalendarIdList(params["event_id"])
    val eventIds = when (eventIdsResult) {
        is CalendarParseResult.Failure ->
            return CalendarParseResult.Failure(eventIdsResult.code, eventIdsResult.message)

        is CalendarParseResult.Success -> eventIdsResult.value
    }
    val query = params.primitiveString("query")
    val beginRaw = params.primitiveString("begin")
    val endRaw = params.primitiveString("end")
    val expectedTitle = params.primitiveString("expected_title")
    val expectedStartRaw = params.primitiveString("expected_start")

    if (eventIds.isNullOrEmpty() && query == null) {
        return CalendarParseResult.Failure(
            "MISSING_EVENT_ID",
            "Provide event_id (string or string[]) as the primary path, or provide query with begin and end.",
        )
    }
    if (eventIds.isNullOrEmpty() && query != null && (beginRaw == null || endRaw == null)) {
        return CalendarParseResult.Failure(
            "TIME_RANGE_REQUIRED",
            "When using query, both begin and end are required. A query is only allowed to delete when it exactly matches one event in the range.",
        )
    }
    if ((beginRaw == null) != (endRaw == null)) {
        return CalendarParseResult.Failure(
            "INVALID_RANGE",
            "begin and end must be provided together.",
        )
    }

    val scope = CalendarDeleteScope.fromWire(params.primitiveString("scope"))
        ?: return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "scope must be 'single' or 'all'.",
        )
    val dryRun = when (val element = params["dry_run"]) {
        null -> false
        is JsonPrimitive -> element.contentOrNull?.toBooleanStrictOrNull()
            ?: return CalendarParseResult.Failure(
                "INVALID_ARGUMENT",
                "dry_run must be true or false.",
            )

        else -> return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "dry_run must be true or false.",
        )
    }

    return CalendarParseResult.Success(
        CalendarDeleteArguments(
            eventIds = eventIds,
            beginRaw = beginRaw,
            endRaw = endRaw,
            query = query,
            scope = scope,
            dryRun = dryRun,
            expectedTitle = expectedTitle,
            expectedStartRaw = expectedStartRaw,
        )
    )
}

internal fun parseCalendarRestoreArguments(
    params: JsonObject,
): CalendarParseResult<CalendarRestoreArguments> {
    val ids = mutableListOf<String>()
    listOf("snapshot_id", "snapshot_ids").forEach { key ->
        when (val result = parseSnapshotIdList(params[key])) {
            is CalendarParseResult.Failure ->
                return CalendarParseResult.Failure(result.code, result.message)
            is CalendarParseResult.Success -> ids += result.value
        }
    }

    val inline = mutableListOf<JsonElement>()
    when (val single = params["snapshot"]) {
        null -> Unit
        is JsonObject -> inline += single
        else -> return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "snapshot must be a snapshot object.",
        )
    }
    when (val many = params["snapshots"]) {
        null -> Unit
        is JsonArray -> {
            many.forEach { element ->
                if (element !is JsonObject) {
                    return CalendarParseResult.Failure(
                        "INVALID_ARGUMENT",
                        "snapshots must be an array of snapshot objects.",
                    )
                }
                inline += element
            }
        }

        else -> return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "snapshots must be an array of snapshot objects.",
        )
    }

    val latest = when (val element = params["latest"]) {
        null -> null
        is JsonPrimitive -> element.contentOrNull?.toBooleanStrictOrNull()
            ?: return CalendarParseResult.Failure(
                "INVALID_ARGUMENT",
                "latest must be true or false.",
            )

        else -> return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "latest must be true or false.",
        )
    }

    val distinctIds = ids.distinct()
    if (distinctIds.size + inline.size > CALENDAR_RESTORE_MAX_BATCH) {
        return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "At most $CALENDAR_RESTORE_MAX_BATCH snapshots can be restored per call.",
        )
    }
    return CalendarParseResult.Success(
        CalendarRestoreArguments(
            snapshotIds = distinctIds,
            inlineSnapshots = inline,
            latest = latest,
        )
    )
}

private fun parseCalendarIdList(
    element: JsonElement?,
): CalendarParseResult<List<Long>?> {
    if (element == null) return CalendarParseResult.Success(null)
    val raw = mutableListOf<String>()
    when (element) {
        is JsonPrimitive -> raw += element.contentOrNull ?: return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "event_id must be a string or an array of strings.",
        )

        is JsonArray -> element.forEach { item ->
            val primitive = item as? JsonPrimitive ?: return CalendarParseResult.Failure(
                "INVALID_ARGUMENT",
                "event_id must be a string or an array of strings.",
            )
            raw += primitive.contentOrNull ?: return CalendarParseResult.Failure(
                "INVALID_ARGUMENT",
                "event_id must be a string or an array of strings.",
            )
        }

        else -> return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "event_id must be a string or an array of strings.",
        )
    }

    val ids = raw.map { value ->
        value.trim().toLongOrNull() ?: return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "event_id must contain numeric calendar event IDs.",
        )
    }.distinct()
    if (ids.isEmpty()) {
        return CalendarParseResult.Failure(
            "MISSING_EVENT_ID",
            "event_id must contain at least one calendar event ID.",
        )
    }
    if (ids.size > CALENDAR_DELETE_MAX_BATCH) {
        return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "At most $CALENDAR_DELETE_MAX_BATCH event IDs can be deleted per call.",
        )
    }
    return CalendarParseResult.Success(ids)
}

private fun parseSnapshotIdList(
    element: JsonElement?,
): CalendarParseResult<List<String>> {
    if (element == null) return CalendarParseResult.Success(emptyList())
    val raw = when (element) {
        is JsonPrimitive -> listOf(element.contentOrNull.orEmpty())
        is JsonArray -> element.map { item ->
            (item as? JsonPrimitive)?.contentOrNull.orEmpty()
        }

        else -> return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "snapshot_id must be a string or an array of strings.",
        )
    }
    val ids = raw.map { it.trim() }.filter { it.isNotEmpty() }
    if (raw.isNotEmpty() && ids.isEmpty()) {
        return CalendarParseResult.Failure(
            "INVALID_ARGUMENT",
            "snapshot_id must contain at least one snapshot ID.",
        )
    }
    return CalendarParseResult.Success(ids)
}

private fun JsonObject.primitiveString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.contentOrNull?.trim()?.takeUnless { it.isEmpty() }
}

internal fun matchCalendarQueryCandidates(
    candidates: List<CalendarQueryCandidate>,
    query: String,
): CalendarQueryMatch {
    val normalizedQuery = normalizeCalendarText(query)
    if (normalizedQuery.isEmpty()) return CalendarQueryMatch.NotFound
    val matching = candidates
        .filter { normalizeCalendarText(it.title).contains(normalizedQuery) }
        .distinctBy { it.eventId to it.startMs }
    return when {
        matching.isEmpty() -> CalendarQueryMatch.NotFound
        matching.size > 1 -> CalendarQueryMatch.Ambiguous(matching)
        else -> {
            val candidate = matching.single()
            if (normalizeCalendarText(candidate.title) == normalizedQuery) {
                CalendarQueryMatch.Unique(candidate)
            } else {
                CalendarQueryMatch.FuzzySingle(candidate)
            }
        }
    }
}

internal fun validateCalendarDeleteTarget(
    snapshot: CalendarEventSnapshot,
    liveTitle: String?,
    liveInstanceStartMs: Long?,
    liveAllDay: Boolean?,
    expectedTitle: String?,
    expectedStart: CalendarExpectedStart?,
    zone: ZoneId = ZoneId.systemDefault(),
): CalendarValidationIssue? {
    if (liveTitle == null || liveInstanceStartMs == null) {
        return CalendarValidationIssue(
            code = "EVENT_GONE",
            message = "The event no longer exists in the calendar provider.",
        )
    }
    if (liveTitle.trim() != snapshot.title.trim()) {
        return CalendarValidationIssue(
            code = "EVENT_CHANGED",
            message = "The event title changed after it was read. Re-query the calendar and try again.",
        )
    }
    if (liveAllDay != null && liveAllDay != snapshot.allDay) {
        return CalendarValidationIssue(
            code = "EVENT_CHANGED",
            message = "The event all-day flag changed after it was read. Re-query the calendar and try again.",
        )
    }
    if (!calendarMomentEquals(snapshot.instanceStartMs, liveInstanceStartMs, snapshot.allDay)) {
        return CalendarValidationIssue(
            code = "EVENT_CHANGED",
            message = "The event start changed after it was read. Re-query the calendar and try again.",
        )
    }
    if (!expectedTitle.isNullOrBlank() && expectedTitle.trim() != liveTitle.trim()) {
        return CalendarValidationIssue(
            code = "EXPECTED_TITLE_MISMATCH",
            message = "expected_title does not match the current event title. Refusing to delete.",
        )
    }
    if (expectedStart != null) {
        val matches = when (expectedStart) {
            is CalendarExpectedStart.OnDate ->
                calendarDateOf(liveInstanceStartMs, allDay = true) == expectedStart.date

            is CalendarExpectedStart.AtInstant ->
                if (liveAllDay == true) {
                    Instant.ofEpochMilli(expectedStart.epochMs).atZone(zone).toLocalDate() ==
                        calendarDateOf(liveInstanceStartMs, allDay = true)
                } else {
                    expectedStart.epochMs == liveInstanceStartMs
                }
        }
        if (!matches) {
            return CalendarValidationIssue(
                code = "EXPECTED_START_MISMATCH",
                message = "expected_start does not match the current event start. Refusing to delete.",
            )
        }
    }
    return null
}

internal fun normalizeCalendarText(value: String): String =
    value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

internal fun calendarMomentEquals(firstMs: Long, secondMs: Long, allDay: Boolean): Boolean =
    if (allDay) {
        calendarDateOf(firstMs, allDay = true) == calendarDateOf(secondMs, allDay = true)
    } else {
        firstMs == secondMs
    }

internal fun calendarDateOf(epochMs: Long, allDay: Boolean): LocalDate =
    if (allDay) {
        Instant.ofEpochMilli(epochMs).atZone(ZoneOffset.UTC).toLocalDate()
    } else {
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()
    }

internal fun formatCalendarEventTime(
    epochMs: Long,
    allDay: Boolean,
    zone: ZoneId = ZoneId.systemDefault(),
): String =
    if (allDay) {
        Instant.ofEpochMilli(epochMs).atZone(ZoneOffset.UTC).toLocalDate().toString()
    } else {
        Instant.ofEpochMilli(epochMs).atZone(zone).withNano(0).toString()
    }

internal object CalendarExDate {
    private val timedFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.US).withZone(ZoneOffset.UTC)
    private val dateFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd", Locale.US).withZone(ZoneOffset.UTC)

    fun tokenFor(instanceStartMs: Long, allDay: Boolean): String =
        if (allDay) {
            dateFormatter.format(Instant.ofEpochMilli(instanceStartMs))
        } else {
            timedFormatter.format(Instant.ofEpochMilli(instanceStartMs))
        }

    fun append(existing: String?, token: String): String? {
        val normalized = normalizeToken(token)
        val tokens = tokens(existing)
        if (tokens.any { normalizeToken(it) == normalized }) return null
        return (tokens + token.trim()).joinToString(",")
    }

    fun remove(existing: String?, token: String): String {
        val normalized = normalizeToken(token)
        val tokens = tokens(existing)
        val remaining = tokens.filterNot { normalizeToken(it) == normalized }
        if (remaining.size == tokens.size) return existing?.trim().orEmpty()
        return remaining.joinToString(",")
    }

    fun contains(existing: String?, token: String): Boolean {
        val normalized = normalizeToken(token)
        return tokens(existing).any { normalizeToken(it) == normalized }
    }

    private fun tokens(existing: String?): List<String> =
        existing.orEmpty()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    private fun normalizeToken(token: String): String =
        token.trim().substringAfter(':').trim().uppercase(Locale.ROOT)
}

internal fun CalendarEventSnapshot.shouldHideCalendarInstance(
    eventId: Long,
    instanceStartMs: Long,
): Boolean {
    if (restored) return false
    val ownEventId = this.eventId
    val relatedIds = buildSet {
        add(ownEventId)
        parentEventId?.let(::add)
        exceptionEventId?.let(::add)
    }
    if (eventId !in relatedIds) return false
    if (strategy == CALENDAR_STRATEGY_DELETE_EVENT) return true
    val targetStart = excludedInstanceStartMs ?: this.instanceStartMs
    return calendarMomentEquals(targetStart, instanceStartMs, allDay)
}
