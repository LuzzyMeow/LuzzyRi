package me.rerere.rikkahub.data.ai.tools.local

import android.provider.CalendarContract
import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.UUID

internal fun executeCalendarDelete(
    context: Context,
    args: JsonElement,
): List<UIMessagePart> {
    val localizedName = context.getString(R.string.luzzy_calendar_tool_delete_display_name)
    return try {
        executeCalendarDeleteInternal(context, args, localizedName)
    } catch (e: Exception) {
        calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = "PROVIDER_ERROR",
                message = "Calendar provider failed: ${e.message ?: e::class.java.simpleName}",
                recovery = "Check calendar permissions and try again. No further writes were attempted.",
            )
        )
    }
}

private fun executeCalendarDeleteInternal(
    context: Context,
    args: JsonElement,
    localizedName: String,
): List<UIMessagePart> {
    val params = runCatching { args.jsonObject }.getOrElse {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = "INVALID_ARGUMENT",
                message = "Arguments must be a JSON object.",
                recovery = "Call calendar_delete with a JSON object.",
            )
        )
    }
    val request = when (val parsed = parseCalendarDeleteArguments(params)) {
        is CalendarParseResult.Failure -> return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = parsed.code,
                message = parsed.message,
                recovery = "Fix the arguments and retry.",
            )
        )

        is CalendarParseResult.Success -> parsed.value
    }

    if (!hasCalendarReadPermission(context)) {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = "NO_PERMISSION",
                message = "Calendar read permission is not granted.",
                recovery = "Enable the calendar permission in the assistant's local tools settings.",
                dryRun = request.dryRun,
            )
        )
    }
    if (!hasCalendarWritePermission(context)) {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = "NO_WRITE_PERMISSION",
                message = "Calendar write permission is not granted; nothing was deleted.",
                recovery = "Enable calendar write permission in the assistant's local tools settings.",
                dryRun = request.dryRun,
            )
        )
    }

    val zone = ZoneId.systemDefault()
    val beginTime = request.beginRaw?.let { raw ->
        runCatching { parseCalendarTime(raw, zone) }.getOrElse {
            return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "INVALID_TIME",
                    message = it.message ?: "Invalid begin time.",
                    recovery = "Use an ISO-8601 date/date-time or epoch milliseconds.",
                    dryRun = request.dryRun,
                )
            )
        }
    }
    val endTime = request.endRaw?.let { raw ->
        runCatching { parseCalendarTime(raw, zone) }.getOrElse {
            return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "INVALID_TIME",
                    message = it.message ?: "Invalid end time.",
                    recovery = "Use an ISO-8601 date/date-time or epoch milliseconds.",
                    dryRun = request.dryRun,
                )
            )
        }
    }
    if (beginTime != null && endTime != null && !beginTime.isBefore(endTime)) {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = "INVALID_RANGE",
                message = "begin must be earlier than end.",
                recovery = "Correct the time range and retry.",
                dryRun = request.dryRun,
            )
        )
    }
    val expectedStartTime = request.expectedStartRaw?.let { raw ->
        runCatching { parseCalendarTime(raw, zone) }.getOrElse {
            return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "INVALID_TIME",
                    message = it.message ?: "Invalid expected_start.",
                    recovery = "Use an ISO-8601 date/date-time or epoch milliseconds.",
                    dryRun = request.dryRun,
                )
            )
        }
    }

    val gateway = CalendarProviderGateway(context)
    val specs = if (request.eventIds != null) {
        request.eventIds.map { CalendarTargetSpec(eventId = it) }
    } else {
        val beginMs = beginTime!!.toInstant().toEpochMilli()
        val endMs = endTime!!.toInstant().toEpochMilli()
        val (candidates, truncated) = gateway.queryInstancesWithMeta(
            beginMs = beginMs,
            endMs = endMs,
            limit = CALENDAR_QUERY_CANDIDATE_LIMIT,
        )
        if (truncated) {
            return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "RANGE_TOO_BROAD",
                    message = "The time range contains more than $CALENDAR_QUERY_CANDIDATE_LIMIT events; " +
                        "the result was truncated, so nothing was deleted.",
                    recovery = "Narrow begin/end, or call calendar_query to get the exact event_id and retry with event_id.",
                    dryRun = request.dryRun,
                )
            )
        }
        when (val match = matchCalendarQueryCandidates(candidates, request.query.orEmpty())) {
            is CalendarQueryMatch.Unique -> {
                val candidate = match.candidate
                listOf(
                    CalendarTargetSpec(
                        eventId = candidate.eventId,
                        selectedStartMs = candidate.startMs,
                        selectedAllDay = candidate.allDay,
                    )
                )
            }

            is CalendarQueryMatch.Ambiguous -> return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "AMBIGUOUS_MATCH",
                    message = "query matched ${match.candidates.size} calendar events in the range. " +
                        "Nothing was deleted. Use event_id to choose one event.",
                    recovery = "Read the candidates below, then call calendar_delete again with the desired event_id.",
                    dryRun = request.dryRun,
                    candidates = match.candidates,
                )
            )

            is CalendarQueryMatch.FuzzySingle -> return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "FUZZY_MATCH",
                    message = "query only fuzzily matched one event. Nothing was deleted because the title " +
                        "did not exactly match '${request.query}'.",
                    recovery = "Use the candidate's event_id, or provide the exact title as query, then retry.",
                    dryRun = request.dryRun,
                    candidates = listOf(match.candidate),
                )
            )

            CalendarQueryMatch.NotFound -> return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_DELETE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "QUERY_NOT_FOUND",
                    message = "query did not match any calendar event in the time range.",
                    recovery = "Call calendar_query to find the event, then use its event_id.",
                    dryRun = request.dryRun,
                )
            )
        }
    }

    val plans = mutableListOf<CalendarDeletePlan>()
    val failures = mutableListOf<CalendarFailure>()
    specs.forEach { spec ->
        when (
            val result = resolveCalendarDeletePlan(
                gateway = gateway,
                request = request,
                spec = spec,
                beginTime = beginTime,
                endTime = endTime,
                expectedStartTime = expectedStartTime,
                zone = zone,
            )
        ) {
            is CalendarPlanResult.Planned -> plans += result.plan
            is CalendarPlanResult.Failed -> failures += result.failure
        }
    }
    if (failures.isNotEmpty()) {
        val payload = calendarErrorPayload(
            toolName = CALENDAR_DELETE_TOOL_NAME,
            localizedName = localizedName,
            code = failures.first().code,
            message = failures.first().message,
            recovery = failures.first().recovery,
            dryRun = request.dryRun,
            candidates = failures.flatMap { it.candidates }.distinctBy { it.eventId to it.startMs },
            failures = failures,
        )
        return calendarToolResult(payload)
    }

    if (request.dryRun) {
        val payload = buildJsonObject {
            put("success", true)
            put("tool", CALENDAR_DELETE_TOOL_NAME)
            put("display_name", CALENDAR_DELETE_DISPLAY_NAME_ZH)
            put("display_name_localized", localizedName)
            put("dry_run", true)
            put("snapshots_persisted", false)
            put("would_delete_count", plans.size)
            put("message", "Preview only: ${plans.size} event(s) would be deleted. No data was written.")
            put("events", buildJsonArray {
                plans.forEach { plan -> add(eventJson(plan.snapshot, persisted = false)) }
            })
            put("snapshots", buildJsonArray {
                plans.forEach { plan -> add(CalendarSnapshotCodec.toJson(plan.snapshot)) }
            })
        }
        return calendarToolResult(payload)
    }

    val store = CalendarSnapshotStore.from(context)
    if (!store.saveAll(plans.map { it.snapshot })) {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_DELETE_TOOL_NAME,
                localizedName = localizedName,
                code = "SNAPSHOT_SAVE_FAILED",
                message = "Could not persist deletion snapshots. Nothing was deleted.",
                recovery = "Free some app storage and retry. Deletion is blocked without a recoverable snapshot.",
                dryRun = false,
            )
        )
    }

    val deleted = mutableListOf<CalendarEventSnapshot>()
    val executionFailures = mutableListOf<CalendarFailureDetail>()
    plans.forEach { plan ->
        when (val outcome = executeCalendarDeletePlan(gateway, plan, store)) {
            is CalendarDeleteOutcome.Success -> deleted += outcome.snapshot
            is CalendarDeleteOutcome.Failure -> {
                if (!outcome.keepSnapshot) {
                    store.remove(listOf(plan.snapshot.snapshotId))
                }
                executionFailures += CalendarFailureDetail(
                    failure = outcome.failure,
                    snapshotId = if (outcome.keepSnapshot) plan.snapshot.snapshotId else null,
                )
            }
        }
    }

    val success = executionFailures.isEmpty()
    val payload = buildJsonObject {
        put("success", success)
        put("tool", CALENDAR_DELETE_TOOL_NAME)
        put("display_name", CALENDAR_DELETE_DISPLAY_NAME_ZH)
        put("display_name_localized", localizedName)
        put("dry_run", false)
        put("deleted_count", deleted.size)
        put(
            "message",
            when {
                success -> "Deleted ${deleted.size} event(s). A restorable snapshot was saved first."
                deleted.isEmpty() -> "No events were deleted."
                else -> "Deleted ${deleted.size} event(s); ${executionFailures.size} failed."
            },
        )
        if (!success) {
            put(
                "error",
                if (deleted.isEmpty()) executionFailures.first().failure.code else "PARTIAL_DELETE",
            )
            if (executionFailures.isNotEmpty()) {
                put("recovery", executionFailures.first().failure.recovery)
            }
        }
        put("events", buildJsonArray {
            deleted.forEach { add(eventJson(it, persisted = true)) }
        })
        put("snapshots", buildJsonArray {
            deleted.forEach { add(CalendarSnapshotCodec.toJson(it)) }
        })
        if (executionFailures.isNotEmpty()) {
            put("errors", buildJsonArray {
                executionFailures.forEach { add(failureJson(it.failure, it.snapshotId)) }
            })
        }
    }
    return calendarToolResult(payload)
}

private data class CalendarTargetSpec(
    val eventId: Long,
    val selectedStartMs: Long? = null,
    val selectedAllDay: Boolean? = null,
)

private data class ResolvedCalendarInstance(
    val startMs: Long,
    val endMs: Long,
    val allDay: Boolean,
)

private data class CalendarDeletePlan(
    val event: CalendarEventRecord,
    val snapshot: CalendarEventSnapshot,
)

private data class CalendarFailure(
    val code: String,
    val message: String,
    val recovery: String = "",
    val candidates: List<CalendarQueryCandidate> = emptyList(),
)

private data class CalendarFailureDetail(
    val failure: CalendarFailure,
    val snapshotId: String?,
)

private sealed interface CalendarPlanResult {
    data class Planned(val plan: CalendarDeletePlan) : CalendarPlanResult
    data class Failed(val failure: CalendarFailure) : CalendarPlanResult
}

private sealed interface InstanceResolution {
    data class Found(val instance: CalendarQueryCandidate) : InstanceResolution
    data class Failed(val failure: CalendarFailure) : InstanceResolution
}

private sealed interface CalendarDeleteOutcome {
    data class Success(val snapshot: CalendarEventSnapshot) : CalendarDeleteOutcome
    data class Failure(
        val failure: CalendarFailure,
        val keepSnapshot: Boolean = false,
    ) : CalendarDeleteOutcome
}

private fun resolveCalendarDeletePlan(
    gateway: CalendarProviderGateway,
    request: CalendarDeleteArguments,
    spec: CalendarTargetSpec,
    beginTime: ZonedDateTime?,
    endTime: ZonedDateTime?,
    expectedStartTime: ZonedDateTime?,
    zone: ZoneId,
): CalendarPlanResult {
    val event = runCatching { gateway.readEvent(spec.eventId) }.getOrNull()
        ?: return CalendarPlanResult.Failed(
            CalendarFailure(
                code = "EVENT_NOT_FOUND",
                message = "Calendar event ${spec.eventId} was not found.",
                recovery = "Run calendar_query again and use a current event_id.",
            )
        )
    val calendar = runCatching { gateway.readCalendar(event.calendarId) }.getOrNull()
        ?: return CalendarPlanResult.Failed(
            CalendarFailure(
                code = "CALENDAR_NOT_FOUND",
                message = "The calendar containing event ${spec.eventId} was not found.",
                recovery = "Run calendar_query again; the event may belong to a removed calendar.",
            )
        )
    if (!calendar.isWritable) {
        return CalendarPlanResult.Failed(
            CalendarFailure(
                code = "READ_ONLY_CALENDAR",
                message = "Calendar '${calendar.displayName}' is read-only " +
                    "(access level ${calendar.accessLevel}, sync_events ${calendar.syncEvents}). " +
                    "Nothing was written.",
                recovery = "Choose an event in a writable, synced calendar. Read-only calendars cannot be deleted from.",
            )
        )
    }
    if (request.scope == CalendarDeleteScope.ALL && event.originalId != null) {
        return CalendarPlanResult.Failed(
            CalendarFailure(
                code = "SERIES_ROOT_REQUIRED",
                message = "Event ${event.eventId} is an exception instance of series ${event.originalId}. " +
                    "scope=all needs the root series event_id.",
                recovery = "Use event_id=${event.originalId} with scope=all, or scope=single for this occurrence.",
            )
        )
    }
    if (
        request.scope == CalendarDeleteScope.SINGLE &&
        event.originalId != null &&
        event.status == android.provider.CalendarContract.Events.STATUS_CANCELED
    ) {
        return CalendarPlanResult.Failed(
            CalendarFailure(
                code = "ALREADY_DELETED",
                message = "This exception occurrence is already canceled.",
                recovery = "Run calendar_query again; this occurrence is not active.",
            )
        )
    }

    val instance = when {
        request.scope == CalendarDeleteScope.ALL -> ResolvedCalendarInstance(
            startMs = event.startMs,
            endMs = event.endMs,
            allDay = event.allDay,
        )

        event.originalId != null -> ResolvedCalendarInstance(
            startMs = event.startMs,
            endMs = event.endMs,
            allDay = event.allDay,
        )

        event.isRecurring -> when (
            val result = resolveRecurringInstance(
                gateway = gateway,
                event = event,
                spec = spec,
                beginTime = beginTime,
                endTime = endTime,
                expectedStartTime = expectedStartTime,
            )
        ) {
            is InstanceResolution.Found -> ResolvedCalendarInstance(
                startMs = result.instance.startMs,
                endMs = result.instance.endMs,
                allDay = result.instance.allDay,
            )

            is InstanceResolution.Failed -> return CalendarPlanResult.Failed(result.failure)
        }

        else -> ResolvedCalendarInstance(
            startMs = event.startMs,
            endMs = event.endMs,
            allDay = event.allDay,
        )
    }

    val strategy = when {
        request.scope == CalendarDeleteScope.ALL -> CALENDAR_STRATEGY_DELETE_EVENT
        event.originalId != null -> CALENDAR_STRATEGY_CANCEL_EXCEPTION_ROW
        event.isRecurring -> CALENDAR_STRATEGY_CANCEL_EXCEPTION
        else -> CALENDAR_STRATEGY_DELETE_EVENT
    }
    val snapshot = buildCalendarSnapshot(
        event = event,
        calendar = calendar,
        instance = instance,
        scope = request.scope,
        strategy = strategy,
        parentEventId = if (strategy == CALENDAR_STRATEGY_CANCEL_EXCEPTION) event.eventId else null,
        excludedInstanceStartMs = if (strategy == CALENDAR_STRATEGY_CANCEL_EXCEPTION) instance.startMs else null,
    )
    val expectedStart = expectedStartTime?.let { expected ->
        if (event.allDay) {
            CalendarExpectedStart.OnDate(expected.toLocalDate())
        } else {
            CalendarExpectedStart.AtInstant(expected.toInstant().toEpochMilli())
        }
    }
    val issue = validateCalendarDeleteTarget(
        snapshot = snapshot,
        liveTitle = event.title,
        liveInstanceStartMs = instance.startMs,
        liveAllDay = instance.allDay,
        expectedTitle = request.expectedTitle,
        expectedStart = expectedStart,
        zone = zone,
    )
    if (issue != null) {
        return CalendarPlanResult.Failed(
            CalendarFailure(
                code = issue.code,
                message = issue.message,
                recovery = "Re-query the event and retry with the current event_id/title/start.",
            )
        )
    }
    return CalendarPlanResult.Planned(
        CalendarDeletePlan(
            event = event,
            snapshot = snapshot,
        )
    )
}

private fun resolveRecurringInstance(
    gateway: CalendarProviderGateway,
    event: CalendarEventRecord,
    spec: CalendarTargetSpec,
    beginTime: ZonedDateTime?,
    endTime: ZonedDateTime?,
    expectedStartTime: ZonedDateTime?,
): InstanceResolution {
    val selected = spec.selectedStartMs
    if (selected != null) {
        val candidate = findInstanceAt(
            gateway = gateway,
            eventId = event.eventId,
            startMs = selected,
            allDay = spec.selectedAllDay ?: event.allDay,
        )
        return if (candidate != null) {
            InstanceResolution.Found(candidate)
        } else {
            InstanceResolution.Failed(
                CalendarFailure(
                    code = "INSTANCE_NOT_FOUND",
                    message = "The selected occurrence of event ${event.eventId} was not found.",
                    recovery = "Run calendar_query again and pick a current occurrence.",
                )
            )
        }
    }
    if (expectedStartTime != null) {
        val targetMs = if (event.allDay) {
            expectedStartTime.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } else {
            expectedStartTime.toInstant().toEpochMilli()
        }
        val candidate = findInstanceAt(
            gateway = gateway,
            eventId = event.eventId,
            startMs = targetMs,
            allDay = event.allDay,
        )
        return if (candidate != null) {
            InstanceResolution.Found(candidate)
        } else {
            InstanceResolution.Failed(
                CalendarFailure(
                    code = "INSTANCE_NOT_FOUND",
                    message = "expected_start did not select an occurrence of event ${event.eventId}.",
                    recovery = "Use a start value from calendar_query, or pass begin/end to narrow the occurrence.",
                )
            )
        }
    }
    if (beginTime != null && endTime != null) {
        val beginMs = beginTime.toInstant().toEpochMilli()
        val endMs = endTime.toInstant().toEpochMilli()
        val candidates = gateway.queryInstances(
            beginMs = beginMs,
            endMs = endMs,
            eventId = event.eventId,
            limit = 100,
        )
        return when {
            candidates.isEmpty() -> InstanceResolution.Failed(
                CalendarFailure(
                    code = "INSTANCE_NOT_FOUND",
                    message = "No occurrence of recurring event ${event.eventId} was found in the range.",
                    recovery = "Widen or correct begin/end, then retry.",
                )
            )

            candidates.size == 1 -> InstanceResolution.Found(candidates.single())
            else -> InstanceResolution.Failed(
                CalendarFailure(
                    code = "AMBIGUOUS_INSTANCE",
                    message = "The range contains ${candidates.size} occurrences of event ${event.eventId}. " +
                        "Nothing was deleted.",
                    recovery = "Narrow begin/end to one occurrence, provide expected_start, or use scope=all.",
                    candidates = candidates.take(20),
                )
            )
        }
    }
    return InstanceResolution.Failed(
        CalendarFailure(
            code = "INSTANCE_REQUIRED",
            message = "Recurring event ${event.eventId} needs a specific occurrence when scope=single.",
            recovery = "Pass begin/end or expected_start for the occurrence, or use scope=all to delete the series.",
        )
    )
}

private fun findInstanceAt(
    gateway: CalendarProviderGateway,
    eventId: Long,
    startMs: Long,
    allDay: Boolean,
): CalendarQueryCandidate? {
    val radius = if (allDay) 2L * 24 * 60 * 60 * 1000 else 2L * 60 * 60 * 1000
    return gateway.queryInstances(
        beginMs = startMs - radius,
        endMs = startMs + radius,
        eventId = eventId,
        limit = 64,
    ).firstOrNull { calendarMomentEquals(it.startMs, startMs, allDay) }
}

private fun buildCalendarSnapshot(
    event: CalendarEventRecord,
    calendar: CalendarRecord,
    instance: ResolvedCalendarInstance,
    scope: CalendarDeleteScope,
    strategy: String,
    parentEventId: Long?,
    excludedInstanceStartMs: Long?,
): CalendarEventSnapshot {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    return CalendarEventSnapshot(
        snapshotId = UUID.randomUUID().toString(),
        createdAt = now,
        deletedAt = now,
        eventId = event.eventId,
        calendarId = event.calendarId,
        calendarName = calendar.displayName,
        accountName = calendar.accountName,
        accountType = calendar.accountType,
        title = event.title,
        description = event.description,
        location = event.location,
        allDay = event.allDay,
        eventStartMs = event.startMs,
        eventEndMs = event.endMs,
        instanceStartMs = instance.startMs,
        instanceEndMs = instance.endMs,
        start = formatCalendarEventTime(instance.startMs, instance.allDay, zone),
        end = if (instance.endMs > 0) {
            formatCalendarEventTime(instance.endMs, instance.allDay, zone)
        } else {
            ""
        },
        duration = event.duration,
        eventTimezone = event.eventTimezone,
        eventEndTimezone = event.eventEndTimezone,
        rrule = event.rrule,
        rdate = event.rdate,
        exdate = event.exdate,
        exrule = event.exrule,
        originalId = event.originalId,
        originalInstanceTime = event.originalInstanceTime,
        originalAllDay = event.originalAllDay,
        status = event.status,
        availability = event.availability,
        hasAlarm = event.hasAlarm,
        scope = scope.wire,
        strategy = strategy,
        parentEventId = parentEventId,
        excludedInstanceStartMs = excludedInstanceStartMs,
        originalExdate = event.exdate,
    )
}

private fun executeCalendarDeletePlan(
    gateway: CalendarProviderGateway,
    plan: CalendarDeletePlan,
    store: CalendarSnapshotStore,
): CalendarDeleteOutcome {
    val snapshot = plan.snapshot
    val live = runCatching { gateway.readEvent(plan.event.eventId) }.getOrNull()
        ?: return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "EVENT_GONE",
                message = "Event ${plan.event.eventId} disappeared before deletion.",
                recovery = "Run calendar_query again; nothing was deleted.",
            )
        )
    if (live.title.trim() != snapshot.title.trim()) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "EVENT_CHANGED",
                message = "Event title changed before deletion. Nothing was deleted.",
                recovery = "Re-query the event and retry.",
            )
        )
    }
    if (live.allDay != snapshot.allDay ||
        !calendarMomentEquals(live.startMs, snapshot.eventStartMs, snapshot.allDay)
    ) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "EVENT_CHANGED",
                message = "Event start or all-day flag changed before deletion. Nothing was deleted.",
                recovery = "Re-query the event and retry.",
            )
        )
    }
    if (snapshot.strategy == CALENDAR_STRATEGY_CANCEL_EXCEPTION) {
        val instanceStillExists = runCatching {
            gateway.hasInstance(
                plan.event.eventId,
                snapshot.instanceStartMs,
                snapshot.allDay,
            )
        }.getOrDefault(false)
        if (!instanceStillExists) {
            return CalendarDeleteOutcome.Failure(
                CalendarFailure(
                    code = "INSTANCE_GONE",
                    message = "The selected recurring occurrence disappeared before deletion.",
                    recovery = "Run calendar_query again and select a current occurrence.",
                )
            )
        }
    }

    return when (snapshot.strategy) {
        CALENDAR_STRATEGY_DELETE_EVENT -> deleteWholeEvent(gateway, plan)
        CALENDAR_STRATEGY_CANCEL_EXCEPTION -> cancelRecurringInstance(gateway, plan, store)
        CALENDAR_STRATEGY_CANCEL_EXCEPTION_ROW -> cancelExceptionRow(gateway, plan)
        else -> CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "UNKNOWN_STRATEGY",
                message = "Unsupported deletion strategy '${snapshot.strategy}'.",
                recovery = "Re-query the event and retry.",
            )
        )
    }
}

private fun deleteWholeEvent(
    gateway: CalendarProviderGateway,
    plan: CalendarDeletePlan,
): CalendarDeleteOutcome {
    val deleted = runCatching { gateway.deleteEvent(plan.event.eventId) }.getOrDefault(0)
    if (deleted <= 0) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "DELETE_FAILED",
                message = "The calendar provider refused to delete event ${plan.event.eventId}.",
                recovery = "Check calendar write permission and whether the calendar is read-only.",
            )
        )
    }
    val stillExists = runCatching { gateway.readEvent(plan.event.eventId) }.getOrNull() != null
    if (stillExists) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "DELETE_NOT_APPLIED",
                message = "The provider reported deletion but event ${plan.event.eventId} is still present.",
                recovery = "Keep the snapshot and use calendar_restore if needed; check the calendar provider.",
            ),
            keepSnapshot = true,
        )
    }
    return CalendarDeleteOutcome.Success(plan.snapshot)
}

private fun cancelRecurringInstance(
    gateway: CalendarProviderGateway,
    plan: CalendarDeletePlan,
    store: CalendarSnapshotStore,
): CalendarDeleteOutcome {
    val snapshot = plan.snapshot
    val instanceStart = snapshot.instanceStartMs
    val instanceEnd = snapshot.instanceEndMs
    val exceptionId = runCatching {
        gateway.insertCanceledException(plan.event, instanceStart, instanceEnd)
    }.getOrNull()
    if (exceptionId == null) {
        return cancelRecurringInstanceWithExdate(gateway, plan, store)
    }

    val updated = snapshot.copy(
        strategy = CALENDAR_STRATEGY_CANCEL_EXCEPTION,
        parentEventId = plan.event.eventId,
        excludedInstanceStartMs = instanceStart,
        exceptionEventId = exceptionId,
    )
    if (!store.save(updated)) {
        val rolledBack = runCatching {
            gateway.deleteException(plan.event.eventId, exceptionId)
        }.getOrDefault(0) > 0
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "SNAPSHOT_SAVE_FAILED",
                message = "Could not update the persisted snapshot with the canceled exception ID.",
                recovery = "Nothing was deleted; free app storage and retry.",
            ),
            keepSnapshot = !rolledBack,
        )
    }
    val exception = runCatching { gateway.readEvent(exceptionId) }.getOrNull()
    if (exception == null ||
        android.provider.CalendarContract.Events.STATUS_CANCELED != exception.status
    ) {
        val rolledBack = runCatching {
            gateway.deleteException(plan.event.eventId, exceptionId)
        }.getOrDefault(0) > 0 || runCatching {
            gateway.readEvent(exceptionId)
        }.getOrNull() == null
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "DELETE_NOT_APPLIED",
                message = "The provider did not keep the canceled occurrence exception.",
                recovery = "Nothing was deleted. Retry or use scope=all if the whole series should be removed.",
            ),
            keepSnapshot = !rolledBack,
        )
    }
    return CalendarDeleteOutcome.Success(updated)
}

private fun cancelRecurringInstanceWithExdate(
    gateway: CalendarProviderGateway,
    plan: CalendarDeletePlan,
    store: CalendarSnapshotStore,
): CalendarDeleteOutcome {
    val snapshot = plan.snapshot
    val existing = plan.event.exdate.takeIf { it.isNotBlank() }
    val token = CalendarExDate.tokenFor(snapshot.instanceStartMs, snapshot.allDay)
    val appended = CalendarExDate.append(existing, token)
        ?: return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "EXDATE_ALREADY_PRESENT",
                message = "The provider rejected the exception and the occurrence is already excluded by EXDATE.",
                recovery = "Run calendar_query again. If the occurrence is still visible, use scope=all.",
            )
        )
    val updated = snapshot.copy(
        strategy = CALENDAR_STRATEGY_EXDATE,
        parentEventId = plan.event.eventId,
        excludedInstanceStartMs = snapshot.instanceStartMs,
        originalExdate = existing,
        appendedExdate = token,
    )
    if (!store.save(updated)) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "SNAPSHOT_SAVE_FAILED",
                message = "Could not persist the EXDATE rollback snapshot.",
                recovery = "Nothing was deleted; free app storage and retry.",
            )
        )
    }
    val changed = runCatching { gateway.updateExdate(plan.event.eventId, appended) }.getOrDefault(0)
    if (changed <= 0) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "EXDATE_UPDATE_FAILED",
                message = "The provider refused to update the recurrence exception list.",
                recovery = "Nothing was deleted. Retry or use scope=all.",
            )
        )
    }
    val stillVisible = runCatching {
        gateway.hasInstance(plan.event.eventId, snapshot.instanceStartMs, snapshot.allDay)
    }.getOrDefault(false)
    if (stillVisible) {
        val rollback = runCatching {
            gateway.updateExdate(plan.event.eventId, existing.orEmpty())
        }.getOrDefault(0) > 0
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "DELETE_NOT_APPLIED",
                message = "The provider accepted EXDATE but still returns the occurrence.",
                recovery = "Try scope=all or manage the recurring event in the system calendar.",
            ),
            keepSnapshot = !rollback,
        )
    }
    return CalendarDeleteOutcome.Success(updated)
}

private fun cancelExceptionRow(
    gateway: CalendarProviderGateway,
    plan: CalendarDeletePlan,
): CalendarDeleteOutcome {
    val originalStatus = plan.snapshot.status
        ?: android.provider.CalendarContract.Events.STATUS_CONFIRMED
    val changed = runCatching {
        gateway.updateEventStatus(
            plan.event.eventId,
            android.provider.CalendarContract.Events.STATUS_CANCELED,
        )
    }.getOrDefault(0)
    if (changed <= 0) {
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "DELETE_FAILED",
                message = "The provider refused to cancel exception event ${plan.event.eventId}.",
                recovery = "Check calendar write permission and retry.",
            )
        )
    }
    val live = runCatching { gateway.readEvent(plan.event.eventId) }.getOrNull()
    if (live?.status != android.provider.CalendarContract.Events.STATUS_CANCELED) {
        val rollback = runCatching {
            gateway.updateEventStatus(plan.event.eventId, originalStatus)
        }.getOrDefault(0) > 0
        return CalendarDeleteOutcome.Failure(
            CalendarFailure(
                code = "DELETE_NOT_APPLIED",
                message = "The exception event did not become canceled.",
                recovery = "Retry, or manage this occurrence in the system calendar.",
            ),
            keepSnapshot = !rollback,
        )
    }
    return CalendarDeleteOutcome.Success(plan.snapshot)
}

internal fun executeCalendarRestore(
    context: Context,
    args: JsonElement,
): List<UIMessagePart> {
    val localizedName = context.getString(R.string.luzzy_calendar_tool_restore_display_name)
    return try {
        executeCalendarRestoreInternal(context, args, localizedName)
    } catch (e: Exception) {
        calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_RESTORE_TOOL_NAME,
                localizedName = localizedName,
                code = "PROVIDER_ERROR",
                message = "Calendar provider failed: ${e.message ?: e::class.java.simpleName}",
                recovery = "Check calendar permissions and try again.",
            )
        )
    }
}

private fun executeCalendarRestoreInternal(
    context: Context,
    args: JsonElement,
    localizedName: String,
): List<UIMessagePart> {
    val params = runCatching { args.jsonObject }.getOrElse {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_RESTORE_TOOL_NAME,
                localizedName = localizedName,
                code = "INVALID_ARGUMENT",
                message = "Arguments must be a JSON object.",
                recovery = "Call calendar_restore with a JSON object.",
            )
        )
    }
    val request = when (val parsed = parseCalendarRestoreArguments(params)) {
        is CalendarParseResult.Failure -> return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_RESTORE_TOOL_NAME,
                localizedName = localizedName,
                code = parsed.code,
                message = parsed.message,
                recovery = "Fix the arguments and retry.",
            )
        )

        is CalendarParseResult.Success -> parsed.value
    }
    if (!hasCalendarReadPermission(context)) {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_RESTORE_TOOL_NAME,
                localizedName = localizedName,
                code = "NO_PERMISSION",
                message = "Calendar read permission is not granted.",
                recovery = "Enable the calendar permission in the assistant's local tools settings.",
            )
        )
    }
    if (!hasCalendarWritePermission(context)) {
        return calendarToolResult(
            calendarErrorPayload(
                toolName = CALENDAR_RESTORE_TOOL_NAME,
                localizedName = localizedName,
                code = "NO_WRITE_PERMISSION",
                message = "Calendar write permission is not granted; nothing was restored.",
                recovery = "Enable calendar write permission in the assistant's local tools settings.",
            )
        )
    }

    val store = CalendarSnapshotStore.from(context)
    val selected = mutableListOf<CalendarEventSnapshot>()
    val preflightFailures = mutableListOf<CalendarFailureDetail>()
    request.snapshotIds.forEach { snapshotId ->
        val snapshot = store.find(snapshotId)
        if (snapshot == null) {
            preflightFailures += CalendarFailureDetail(
                failure = CalendarFailure(
                    code = "SNAPSHOT_NOT_FOUND",
                    message = "Snapshot $snapshotId was not found on this device.",
                    recovery = "Use a snapshot_id returned by calendar_delete, or pass the snapshot object inline.",
                ),
                snapshotId = snapshotId,
            )
        } else {
            selected += snapshot
        }
    }
    request.inlineSnapshots.forEach { element ->
        val decoded = runCatching { CalendarSnapshotCodec.decodeOne(element) }
        val snapshot = decoded.getOrNull()
        if (snapshot == null) {
            preflightFailures += CalendarFailureDetail(
                failure = CalendarFailure(
                    code = "INVALID_SNAPSHOT",
                    message = "A snapshot object could not be decoded: ${decoded.exceptionOrNull()?.message}",
                    recovery = "Pass a snapshot exactly as returned by calendar_delete.",
                ),
                snapshotId = null,
            )
            return@forEach
        }
        // 只信任本机删除时落库的快照；内联对象仅用于定位同 ID 快照，防止篡改字段诱导恢复写入。
        val stored = snapshot.snapshotId.takeIf { it.isNotBlank() }?.let(store::find)
        if (stored == null) {
            preflightFailures += CalendarFailureDetail(
                failure = CalendarFailure(
                    code = "UNTRUSTED_SNAPSHOT",
                    message = "Inline snapshot ${snapshot.snapshotId.ifBlank { "(no id)" }} was not found in this device's deletion records.",
                    recovery = "Use the snapshot_id returned by calendar_delete on this device; inline snapshots cannot be edited or imported.",
                ),
                snapshotId = snapshot.snapshotId.takeIf { it.isNotBlank() },
            )
            return@forEach
        }
        selected += stored
    }
    if (selected.isEmpty() && preflightFailures.isEmpty()) {
        if (request.latest == false) {
            return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_RESTORE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "NO_SNAPSHOT_SELECTED",
                    message = "No snapshot_id or inline snapshot was provided, and latest=false.",
                    recovery = "Pass snapshot_id/snapshots, or omit them to restore the latest active snapshot.",
                )
            )
        }
        val latest = store.latest()
        if (latest == null) {
            return calendarToolResult(
                calendarErrorPayload(
                    toolName = CALENDAR_RESTORE_TOOL_NAME,
                    localizedName = localizedName,
                    code = "NO_SNAPSHOT",
                    message = "No active deletion snapshot is available to restore.",
                    recovery = "Delete an event with calendar_delete first, then use the returned snapshot_id.",
                )
            )
        }
        selected += latest
    }

    val deduplicated = selected.distinctBy { it.snapshotId }
    val gateway = CalendarProviderGateway(context)
    val restored = mutableListOf<CalendarRestoreSuccess>()
    val failures = preflightFailures.toMutableList()
    deduplicated.forEach { snapshot ->
        if (snapshot.restored) {
            failures += CalendarFailureDetail(
                failure = CalendarFailure(
                    code = "ALREADY_RESTORED",
                    message = "Snapshot ${snapshot.snapshotId} was already restored.",
                    recovery = "Use a newer snapshot or run calendar_query to verify the event.",
                ),
                snapshotId = snapshot.snapshotId,
            )
            return@forEach
        }
        if (snapshot.eventId <= 0L || snapshot.instanceStartMs <= 0L) {
            failures += CalendarFailureDetail(
                failure = CalendarFailure(
                    code = "INVALID_SNAPSHOT",
                    message = "Snapshot ${snapshot.snapshotId} is missing event_id or instance_start_ms.",
                    recovery = "Use a snapshot returned by calendar_delete.",
                ),
                snapshotId = snapshot.snapshotId,
            )
            return@forEach
        }
        when (val outcome = restoreSnapshot(gateway, store, snapshot)) {
            is CalendarRestoreOutcome.Success -> restored += outcome.value
            is CalendarRestoreOutcome.Failure -> failures += CalendarFailureDetail(
                failure = outcome.failure,
                snapshotId = snapshot.snapshotId,
            )
        }
    }

    val success = failures.isEmpty()
    val payload = buildJsonObject {
        put("success", success)
        put("tool", CALENDAR_RESTORE_TOOL_NAME)
        put("display_name", CALENDAR_RESTORE_DISPLAY_NAME_ZH)
        put("display_name_localized", localizedName)
        put("restored_count", restored.size)
        put(
            "message",
            when {
                success -> "Restored ${restored.size} calendar event(s)."
                restored.isEmpty() -> "No events were restored."
                else -> "Restored ${restored.size} event(s); ${failures.size} failed."
            },
        )
        if (!success) {
            put("error", if (restored.isEmpty()) failures.first().failure.code else "PARTIAL_RESTORE")
            if (failures.isNotEmpty()) {
                put("recovery", failures.first().failure.recovery)
            }
        }
        put("events", buildJsonArray {
            restored.forEach { add(restoredEventJson(it)) }
        })
        put("snapshots", buildJsonArray {
            restored.forEach { add(CalendarSnapshotCodec.toJson(it.snapshot)) }
        })
        if (failures.isNotEmpty()) {
            put("errors", buildJsonArray {
                failures.forEach { add(failureJson(it.failure, it.snapshotId)) }
            })
        }
    }
    return calendarToolResult(payload)
}

private data class CalendarRestoreSuccess(
    val snapshot: CalendarEventSnapshot,
    val restoredEventId: Long?,
    val mode: String,
    val calendarName: String,
    val calendarFallback: Boolean,
    val warnings: List<String>,
)

private sealed interface CalendarRestoreOutcome {
    data class Success(val value: CalendarRestoreSuccess) : CalendarRestoreOutcome
    data class Failure(val failure: CalendarFailure) : CalendarRestoreOutcome
}

private fun restoreSnapshot(
    gateway: CalendarProviderGateway,
    store: CalendarSnapshotStore,
    snapshot: CalendarEventSnapshot,
): CalendarRestoreOutcome = when (snapshot.strategy) {
    CALENDAR_STRATEGY_DELETE_EVENT -> restoreDeletedEvent(gateway, store, snapshot)
    CALENDAR_STRATEGY_CANCEL_EXCEPTION -> restoreCanceledException(gateway, store, snapshot)
    CALENDAR_STRATEGY_CANCEL_EXCEPTION_ROW -> restoreCanceledExceptionRow(gateway, store, snapshot)
    CALENDAR_STRATEGY_EXDATE -> restoreExdate(gateway, store, snapshot)
    else -> CalendarRestoreOutcome.Failure(
        CalendarFailure(
            code = "UNKNOWN_STRATEGY",
            message = "Snapshot ${snapshot.snapshotId} uses unknown strategy '${snapshot.strategy}'.",
            recovery = "Use a snapshot returned by this version of calendar_delete.",
        )
    )
}

private fun restoreDeletedEvent(
    gateway: CalendarProviderGateway,
    store: CalendarSnapshotStore,
    snapshot: CalendarEventSnapshot,
): CalendarRestoreOutcome {
    val originalCalendar = runCatching { gateway.readCalendar(snapshot.calendarId) }.getOrNull()
    val targetCalendar = originalCalendar?.takeIf { it.isWritable }
        ?: runCatching { gateway.findWritableCalendar() }.getOrNull()
        ?: return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "NO_WRITABLE_CALENDAR",
                message = "No writable calendar is available to restore event '${snapshot.title}'.",
                recovery = "Enable calendar sync/write access or add a writable calendar account.",
            )
        )
    val fallback = originalCalendar?.id != targetCalendar.id
    val newEventId = runCatching {
        gateway.insertSnapshotEvent(snapshot, targetCalendar.id)
    }.getOrNull() ?: return CalendarRestoreOutcome.Failure(
        CalendarFailure(
            code = "RESTORE_FAILED",
            message = "The calendar provider refused to insert the restored event.",
            recovery = "Check calendar write permission and whether the target calendar is writable.",
        )
    )
    val warnings = buildList {
        if (fallback) {
            add(
                "The original calendar '${snapshot.calendarName}' is no longer writable. " +
                    "Restored into '${targetCalendar.displayName}' instead."
            )
        }
        if (snapshot.hasAlarm) {
            add("Calendar alarms are not included in snapshots and were not restored.")
        }
    }
    return CalendarRestoreOutcome.Success(
        markRestoreSuccess(
            store = store,
            snapshot = snapshot,
            restoredEventId = newEventId,
            mode = "inserted",
            calendarName = targetCalendar.displayName,
            calendarFallback = fallback,
            warnings = warnings,
        )
    )
}

private fun restoreCanceledException(
    gateway: CalendarProviderGateway,
    store: CalendarSnapshotStore,
    snapshot: CalendarEventSnapshot,
): CalendarRestoreOutcome {
    val parentId = snapshot.parentEventId ?: snapshot.eventId
    val parent = runCatching { gateway.readEvent(parentId) }.getOrNull()
        ?: return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "PARENT_EVENT_GONE",
                message = "The recurring series $parentId no longer exists.",
                recovery = "The occurrence cannot be re-enabled because its series is gone.",
            )
        )
    val parentCalendar = runCatching { gateway.readCalendar(parent.calendarId) }.getOrNull()
    if (parentCalendar?.isWritable != true) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "READ_ONLY_CALENDAR",
                message = "The series calendar is no longer writable; the canceled occurrence cannot be re-enabled.",
                recovery = "Enable calendar sync/write access or restore into a writable calendar.",
            )
        )
    }
    val exceptionId = snapshot.exceptionEventId
        ?: runCatching {
            gateway.findCanceledException(parentId, snapshot.instanceStartMs)?.eventId
        }.getOrNull()
    if (exceptionId != null) {
        val exception = runCatching { gateway.readEvent(exceptionId) }.getOrNull()
        if (exception != null && exception.status != CalendarContract.Events.STATUS_CANCELED) {
            return CalendarRestoreOutcome.Failure(
                CalendarFailure(
                    code = "EXCEPTION_CHANGED",
                    message = "Canceled exception $exceptionId has been edited since the snapshot was taken.",
                    recovery = "Run calendar_query and manage the occurrence in the system calendar instead of restoring this snapshot.",
                )
            )
        }
        if (
            exception != null &&
            (exception.originalId != parentId ||
                exception.originalInstanceTime != snapshot.instanceStartMs)
        ) {
            return CalendarRestoreOutcome.Failure(
                CalendarFailure(
                    code = "INVALID_SNAPSHOT",
                    message = "Snapshot ${snapshot.snapshotId} does not point to the expected canceled exception.",
                    recovery = "Use a snapshot returned by calendar_delete; do not edit snapshot fields.",
                )
            )
        }
        val deleted = runCatching {
            gateway.deleteException(parentId, exceptionId)
        }.getOrDefault(0)
        if (deleted <= 0 && runCatching { gateway.readEvent(exceptionId) }.getOrNull() != null) {
            return CalendarRestoreOutcome.Failure(
                CalendarFailure(
                    code = "RESTORE_FAILED",
                    message = "The provider refused to remove canceled exception $exceptionId.",
                    recovery = "Retry, or remove the exception in the system calendar.",
                )
            )
        }
    } else {
        val visible = runCatching {
            gateway.hasInstance(parentId, snapshot.instanceStartMs, snapshot.allDay)
        }.getOrDefault(false)
        if (!visible) {
            return CalendarRestoreOutcome.Failure(
                CalendarFailure(
                    code = "EXCEPTION_NOT_FOUND",
                    message = "No canceled exception or visible occurrence was found for this snapshot.",
                    recovery = "Run calendar_query; the series may have changed or been deleted.",
                )
            )
        }
    }
    return CalendarRestoreOutcome.Success(
        markRestoreSuccess(
            store = store,
            snapshot = snapshot,
            restoredEventId = parent.eventId,
            mode = "instance_reenabled",
            calendarName = snapshot.calendarName,
            calendarFallback = false,
            warnings = emptyList(),
        )
    )
}

private fun restoreCanceledExceptionRow(
    gateway: CalendarProviderGateway,
    store: CalendarSnapshotStore,
    snapshot: CalendarEventSnapshot,
): CalendarRestoreOutcome {
    val live = runCatching { gateway.readEvent(snapshot.eventId) }.getOrNull()
        ?: return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "EVENT_GONE",
                message = "Exception event ${snapshot.eventId} no longer exists.",
                recovery = "Run calendar_query; the event may have been removed.",
            )
        )
    if (snapshot.originalId == null || live.originalId != snapshot.originalId) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "INVALID_SNAPSHOT",
                message = "Snapshot ${snapshot.snapshotId} does not describe the expected exception event.",
                recovery = "Use a snapshot returned by calendar_delete; do not edit snapshot fields.",
            )
        )
    }
    val liveCalendar = runCatching { gateway.readCalendar(live.calendarId) }.getOrNull()
    if (liveCalendar?.isWritable != true) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "READ_ONLY_CALENDAR",
                message = "The exception event's calendar is no longer writable.",
                recovery = "Enable calendar sync/write access or manage the occurrence in the system calendar.",
            )
        )
    }
    if (live.status != android.provider.CalendarContract.Events.STATUS_CANCELED) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "EXCEPTION_CHANGED",
                message = "Exception event ${snapshot.eventId} has been edited since the snapshot was taken.",
                recovery = "Run calendar_query and manage the occurrence in the system calendar.",
            )
        )
    }
    val restoreStatus = snapshot.status ?: android.provider.CalendarContract.Events.STATUS_CONFIRMED
    val changed = runCatching {
        gateway.updateEventStatus(snapshot.eventId, restoreStatus)
    }.getOrDefault(0)
    if (changed <= 0) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "RESTORE_FAILED",
                message = "The provider refused to restore exception status for event ${snapshot.eventId}.",
                recovery = "Check calendar write permission and retry.",
            )
        )
    }
    return CalendarRestoreOutcome.Success(
        markRestoreSuccess(
            store = store,
            snapshot = snapshot,
            restoredEventId = snapshot.eventId,
            mode = "status_restored",
            calendarName = snapshot.calendarName,
            calendarFallback = false,
            warnings = emptyList(),
        )
    )
}

private fun restoreExdate(
    gateway: CalendarProviderGateway,
    store: CalendarSnapshotStore,
    snapshot: CalendarEventSnapshot,
): CalendarRestoreOutcome {
    val parentId = snapshot.parentEventId ?: snapshot.eventId
    val parent = runCatching { gateway.readEvent(parentId) }.getOrNull()
        ?: return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "PARENT_EVENT_GONE",
                message = "The recurring series $parentId no longer exists.",
                recovery = "The occurrence cannot be re-enabled because its series is gone.",
            )
        )
    if (!parent.isRecurring) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "INVALID_SNAPSHOT",
                message = "Snapshot ${snapshot.snapshotId} expects a recurring series, but $parentId is not recurring.",
                recovery = "Use a snapshot returned by calendar_delete; do not edit snapshot fields.",
            )
        )
    }
    val parentCalendar = runCatching { gateway.readCalendar(parent.calendarId) }.getOrNull()
    if (parentCalendar?.isWritable != true) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "READ_ONLY_CALENDAR",
                message = "The series calendar is no longer writable; the exclusion cannot be removed.",
                recovery = "Enable calendar sync/write access or manage the recurring event in the system calendar.",
            )
        )
    }
    val token = snapshot.appendedExdate
        ?: CalendarExDate.tokenFor(snapshot.instanceStartMs, snapshot.allDay)
    if (!CalendarExDate.contains(parent.exdate, token)) {
        val visible = runCatching {
            gateway.hasInstance(parentId, snapshot.instanceStartMs, snapshot.allDay)
        }.getOrDefault(false)
        if (visible) {
            return CalendarRestoreOutcome.Success(
                markRestoreSuccess(
                    store = store,
                    snapshot = snapshot,
                    restoredEventId = parentId,
                    mode = "already_visible",
                    calendarName = snapshot.calendarName,
                    calendarFallback = false,
                    warnings = emptyList(),
                )
            )
        }
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "EXDATE_NOT_FOUND",
                message = "The expected EXDATE exclusion is no longer present, but the occurrence is not visible.",
                recovery = "Run calendar_query; the series may have changed or been deleted.",
            )
        )
    }
    val restoredExdate = CalendarExDate.remove(parent.exdate, token)
    val changed = runCatching {
        gateway.updateExdate(parentId, restoredExdate)
    }.getOrDefault(0)
    if (changed <= 0) {
        return CalendarRestoreOutcome.Failure(
            CalendarFailure(
                code = "RESTORE_FAILED",
                message = "The provider refused to remove the EXDATE exclusion.",
                recovery = "Retry, or manage the recurring event in the system calendar.",
            )
        )
    }
    return CalendarRestoreOutcome.Success(
        markRestoreSuccess(
            store = store,
            snapshot = snapshot,
            restoredEventId = parentId,
            mode = "exdate_removed",
            calendarName = snapshot.calendarName,
            calendarFallback = false,
            warnings = emptyList(),
        )
    )
}

private fun markRestoreSuccess(
    store: CalendarSnapshotStore,
    snapshot: CalendarEventSnapshot,
    restoredEventId: Long?,
    mode: String,
    calendarName: String,
    calendarFallback: Boolean,
    warnings: List<String>,
): CalendarRestoreSuccess {
    val persisted = store.find(snapshot.snapshotId) != null
    var markFailed = false
    val updated = if (persisted) {
        store.markRestored(snapshot.snapshotId, restoredEventId)
            ?: snapshot.copy(
                restored = true,
                restoredAt = System.currentTimeMillis(),
                restoredEventId = restoredEventId,
            ).also {
                markFailed = store.find(snapshot.snapshotId)?.restored != true
            }
    } else {
        snapshot.copy(
            restored = true,
            restoredAt = System.currentTimeMillis(),
            restoredEventId = restoredEventId,
        )
    }
    val extraWarnings = if (markFailed) {
        listOf("The snapshot could not be marked as restored on disk; avoid retrying this snapshot.")
    } else {
        emptyList()
    }
    return CalendarRestoreSuccess(
        snapshot = updated,
        restoredEventId = restoredEventId,
        mode = mode,
        calendarName = calendarName,
        calendarFallback = calendarFallback,
        warnings = warnings + extraWarnings,
    )
}

private fun calendarToolResult(payload: JsonObject): List<UIMessagePart> =
    listOf(UIMessagePart.Text(payload.toString()))

private fun calendarErrorPayload(
    toolName: String,
    localizedName: String,
    code: String,
    message: String,
    recovery: String,
    dryRun: Boolean? = null,
    candidates: List<CalendarQueryCandidate> = emptyList(),
    failures: List<CalendarFailure> = emptyList(),
): JsonObject = buildJsonObject {
    put("success", false)
    put("tool", toolName)
    put(
        "display_name",
        if (toolName == CALENDAR_RESTORE_TOOL_NAME) {
            CALENDAR_RESTORE_DISPLAY_NAME_ZH
        } else {
            CALENDAR_DELETE_DISPLAY_NAME_ZH
        },
    )
    put("display_name_localized", localizedName)
    if (dryRun != null) put("dry_run", dryRun)
    put("error", code)
    put("message", message)
    put("recovery", recovery)
    put("events", buildJsonArray {})
    put("snapshots", buildJsonArray {})
    if (candidates.isNotEmpty()) {
        put("candidates", buildJsonArray {
            candidates.forEach { add(candidateJson(it)) }
        })
    }
    if (failures.isNotEmpty()) {
        put("errors", buildJsonArray {
            failures.forEach { add(failureJson(it, null)) }
        })
    }
}

private fun failureJson(
    failure: CalendarFailure,
    snapshotId: String?,
): JsonObject = buildJsonObject {
    put("error", failure.code)
    put("message", failure.message)
    if (failure.recovery.isNotBlank()) put("recovery", failure.recovery)
    if (snapshotId != null) put("snapshot_id", snapshotId)
    if (failure.candidates.isNotEmpty()) {
        put("candidates", buildJsonArray {
            failure.candidates.forEach { add(candidateJson(it)) }
        })
    }
}

private fun candidateJson(candidate: CalendarQueryCandidate): JsonObject = buildJsonObject {
    put("event_id", candidate.eventId)
    put("title", candidate.title)
    put("start", formatCalendarEventTime(candidate.startMs, candidate.allDay))
    put(
        "end",
        if (candidate.endMs > 0) formatCalendarEventTime(candidate.endMs, candidate.allDay) else "",
    )
    put("all_day", candidate.allDay)
    put("calendar", candidate.calendarName)
}

private fun eventJson(
    snapshot: CalendarEventSnapshot,
    persisted: Boolean,
): JsonObject = buildJsonObject {
    put("event_id", snapshot.eventId)
    put("title", snapshot.title)
    put("start", snapshot.start)
    put("end", snapshot.end)
    put("all_day", snapshot.allDay)
    put("calendar", snapshot.calendarName)
    put("scope", snapshot.scope)
    put("strategy", snapshot.strategy)
    put("snapshot_id", snapshot.snapshotId)
    put("persisted", persisted)
    snapshot.parentEventId?.let { put("parent_event_id", it) }
    snapshot.exceptionEventId?.let { put("exception_event_id", it) }
}

private fun restoredEventJson(success: CalendarRestoreSuccess): JsonObject = buildJsonObject {
    put("event_id", success.snapshot.eventId)
    put("old_event_id", success.snapshot.eventId)
    success.restoredEventId?.let { put("new_event_id", it) }
    put("title", success.snapshot.title)
    put("start", success.snapshot.start)
    put("end", success.snapshot.end)
    put("all_day", success.snapshot.allDay)
    put("calendar", success.calendarName)
    put("mode", success.mode)
    put("strategy", success.snapshot.strategy)
    put("snapshot_id", success.snapshot.snapshotId)
    put("calendar_fallback", success.calendarFallback)
    if (success.warnings.isNotEmpty()) {
        put("warnings", JsonArray(success.warnings.map { kotlinx.serialization.json.JsonPrimitive(it) }))
    }
}
