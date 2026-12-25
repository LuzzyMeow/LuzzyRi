package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import me.rerere.ai.provider.trpg.TrpgRouteSnapshotV1
import me.rerere.ai.provider.trpg.TrpgSingleRequestException
import me.rerere.ai.provider.trpg.TrpgTokenUsageV1
import me.rerere.rikkahub.data.trpg.repository.FakeTrpgRuntimeRepository
import me.rerere.rikkahub.data.trpg.repository.TrpgSubmitTurnResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgTurnServiceTest {
    private class TestTimeSource : TrpgTimeSource {
        var epoch = 1_000L
        var mono = 1_000L
        override fun nowEpochMs(): Long = epoch++
        override fun nowMonoMs(): Long = mono++
    }

    private class CountingToolHost : TrpgToolHost {
        var readCalls = 0
        var proposeCalls = 0
        var checkCalls = 0
        override suspend fun read(
            call: TrpgValidatedToolCall.Read,
            context: TrpgToolCallContext,
        ): TrpgToolResult {
            readCalls += 1
            return TrpgToolResult(true, mapOf("code" to "OK", "section" to call.section))
        }

        override suspend fun propose(
            call: TrpgValidatedToolCall.Propose,
            context: TrpgToolCallContext,
        ): TrpgToolResult {
            proposeCalls += 1
            return TrpgToolResult(true, mapOf("code" to "OK", "optionRef" to call.optionRef))
        }

        override suspend fun check(
            call: TrpgValidatedToolCall.Check,
            context: TrpgToolCallContext,
        ): TrpgToolResult {
            checkCalls += 1
            val checkRef = TrpgToolSchema.checkRef(context.turnId, call.checkDefId)
            return TrpgToolResult(true, mapOf("code" to "OK", "requestedCheckRef" to call.checkRef, "checkRef" to checkRef, "face" to 12))
        }
    }

    private data class Fixture(
        val repository: FakeTrpgRuntimeRepository,
        val generator: FakeTrpgChatGenerator,
        val toolHost: CountingToolHost,
        val service: TrpgTurnService,
        val time: TestTimeSource,
        val route: TrpgResolvedRoute,
        val reducer: TrpgWorldReducer = TestTrpgWorldReducer(),
    )

    private fun routeSnapshot(
        providerId: String = "provider-1",
        apiModelId: String = "model-1",
        contextWindow: Int = 16_384,
    ) = TrpgRouteSnapshotV1(
        providerId = providerId,
        endpoint = "https://api.example.com/v1/chat/completions",
        apiModelId = apiModelId,
        allowedKeyIds = listOf("key-1", "key-2"),
        contextWindow = contextWindow,
        verifiedAt = 1,
    )

    private fun resolvedRoute(
        snapshot: TrpgRouteSnapshotV1 = routeSnapshot(),
    ): TrpgResolvedRoute = TrpgResolvedRoute(
        snapshot = snapshot,
        apiKeys = mapOf("key-1" to "secret-key-1", "key-2" to "secret-key-2"),
    ).requireValid()

    private fun setup(
        stateJson: String = """{"loc":"start","playNo":0}""",
        reducer: TrpgWorldReducer = TestTrpgWorldReducer(),
        snapshot: TrpgRouteSnapshotV1 = routeSnapshot(),
    ): Fixture {
        val time = TestTimeSource()
        val repository = FakeTrpgRuntimeRepository().apply { installSave(stateJson = stateJson) }
        val generator = FakeTrpgChatGenerator()
        val toolHost = CountingToolHost()
        val service = TrpgTurnService(
            repository = repository,
            generator = generator,
            toolHost = toolHost,
            reducer = reducer,
            leaseRegistry = InMemoryTrpgLeaseRegistry(time = time),
            narrationBinder = TrpgNarrationBinder(),
            time = time,
        )
        return Fixture(
            repository = repository,
            generator = generator,
            toolHost = toolHost,
            service = service,
            time = time,
            route = resolvedRoute(snapshot),
            reducer = reducer,
        )
    }

    private suspend fun submit(
        fixture: Fixture,
        actionId: String = "action-1",
        text: String = "调查房间",
        route: TrpgResolvedRoute = fixture.route,
    ): TrpgSubmitTurnResult = fixture.service.submitAction(
        TrpgSubmitActionRequest(
            saveId = "save-1",
            actionId = actionId,
            actionText = text,
            route = route,
        )
    )

    private suspend fun run(
        fixture: Fixture,
        turnId: String,
        runnerId: String = "runner-1",
        route: TrpgResolvedRoute = fixture.route,
    ): TrpgTurnOutcome = fixture.service.runTurn(
        TrpgRunTurnRequest(
            saveId = "save-1",
            turnId = turnId,
            route = route,
            runnerId = runnerId,
        )
    )

    @Test
    fun `happy path reserves dispatches settles seals and commits once`() = runTest {
        val fixture = setup()
        fixture.generator.enqueue(
            scriptedResponse(
                responseId = "plan-1",
                usage = TrpgTokenUsageV1(promptTokens = 100, completionTokens = 50, totalTokens = 150),
            )
        )
        fixture.generator.enqueue(
            scriptedResponse(
                responseId = "narrate-1",
                text = "你推开门，看见房间里有一盏灯。",
                usage = TrpgTokenUsageV1(promptTokens = 120, completionTokens = 40, totalTokens = 160),
            )
        )
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId)
        assertTrue(outcome is TrpgTurnOutcome.Committed)
        val committed = outcome as TrpgTurnOutcome.Committed
        assertEquals(1, committed.commitSequence)
        assertEquals("save-1", committed.saveId)
        assertEquals("你推开门，看见房间里有一盏灯。", committed.narration.body)
        assertEquals(TrpgNarrationEnvelopeV1.MODE_MODEL, committed.narration.mode)
        assertNull(committed.narration.templateId)
        assertTrue(committed.publicTurnJson.contains("narrationDigestHex"))
        assertTrue(committed.publicTurnJson.contains("publicResultDigestHex"))

        val commit = fixture.repository.getCommit("save-1", 1)
        assertNotNull(commit)
        assertEquals("PLAY", commit!!.kind)
        assertEquals(submitted.turn.turnId, commit.turnId)
        assertNotNull(commit.patchJson)
        assertEquals(1, fixture.repository.save!!.headSeq)
        assertEquals(null, fixture.repository.getActiveTurn("save-1"))
        assertNull(fixture.repository.snapshots["save-1" to 1])

        val attempts = fixture.repository.attempts.values.toList()
        assertEquals(2, attempts.size)
        assertEquals(listOf("SETTLED", "SETTLED"), attempts.map { it.state })
        assertEquals(listOf("REPORTED", "REPORTED"), attempts.map { it.usageStatus })
        assertEquals(listOf(150L, 160L), attempts.map { it.settledUnits })
        assertEquals(listOf("key-1", "key-2"), fixture.generator.dispatchedKeys)
        assertTrue(fixture.generator.preparedBodies.all { it.isNotEmpty() })

        val replay = run(fixture, submitted.turn.turnId, runnerId = "runner-2")
        assertTrue(replay is TrpgTurnOutcome.Committed)
        assertEquals(1, (replay as TrpgTurnOutcome.Committed).commitSequence)
        assertEquals(2, fixture.generator.dispatchCalls)
    }

    @Test
    fun `EOF without terminal is FAILED_PROTOCOL and leaves an unknown attempt`() = runTest {
        val fixture = setup()
        fixture.generator.enqueueFailure(TrpgSingleRequestException("EOF_WITHOUT_TERMINAL"))
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId)
        assertTrue(outcome is TrpgTurnOutcome.Failed)
        val failed = outcome as TrpgTurnOutcome.Failed
        assertEquals("FAILED_PROTOCOL", failed.phase)
        assertEquals("EOF_WITHOUT_TERMINAL", failed.errorCode)
        assertNull(fixture.repository.getCommit("save-1", 1))
        val attempt = fixture.repository.attempts.values.single()
        assertEquals("UNKNOWN", attempt.state)
        assertEquals("UNKNOWN", attempt.usageStatus)
        assertNull(attempt.settledUnits)
        assertEquals("EOF_WITHOUT_TERMINAL", attempt.errorCode)
        assertEquals("FAILED", fixture.repository.steps.values.single().status)
        assertEquals(0, fixture.repository.save!!.headSeq)
    }

    @Test
    fun `missing terminal flag is rejected before seal`() = runTest {
        val fixture = setup()
        fixture.generator.enqueue(scriptedResponse(terminalSeen = false))
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId) as TrpgTurnOutcome.Failed
        assertEquals("FAILED_PROTOCOL", outcome.phase)
        assertEquals("EOF_WITHOUT_TERMINAL", outcome.errorCode)
        assertEquals("UNKNOWN", fixture.repository.attempts.values.single().state)
        assertNull(fixture.repository.getCommit("save-1", 1))
    }

    @Test
    fun `absent usage settles UNKNOWN but still commits a valid response`() = runTest {
        val fixture = setup()
        fixture.generator.enqueue(scriptedResponse(responseId = "plan-no-usage", usage = null))
        fixture.generator.enqueue(
            scriptedResponse(responseId = "narrate-no-usage", text = "平静地结束。", usage = null)
        )
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId)
        assertTrue(outcome is TrpgTurnOutcome.Committed)
        assertEquals(1, (outcome as TrpgTurnOutcome.Committed).commitSequence)
        val attempts = fixture.repository.attempts.values.toList()
        assertEquals(2, attempts.size)
        assertTrue(attempts.all { it.state == "UNKNOWN" })
        assertTrue(attempts.all { it.usageStatus == "UNKNOWN" })
        assertTrue(attempts.all { it.settledUnits == null })
        assertEquals(2, attempts.count { it.errorCode == "UNKNOWN_USAGE" })
    }

    @Test
    fun `per-step attempt budget stops after two physical failures`() = runTest {
        val fixture = setup()
        fixture.generator.enqueueFailure(TrpgSingleRequestException("HTTP_500"))
        fixture.generator.enqueueFailure(TrpgSingleRequestException("HTTP_503"))
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId) as TrpgTurnOutcome.Failed
        assertEquals("RETRYABLE_FAILED", outcome.phase)
        assertEquals("HTTP_503", outcome.errorCode)
        assertEquals(2, fixture.generator.dispatchCalls)
        assertEquals(2, fixture.repository.attempts.size)
        assertEquals(listOf("UNKNOWN", "UNKNOWN"), fixture.repository.attempts.values.map { it.state })
        assertEquals(listOf("HTTP_500", "HTTP_503"), fixture.repository.attempts.values.map { it.errorCode })
        assertNull(fixture.repository.getCommit("save-1", 1))
    }

    @Test
    fun `stream interruption after event is not retried and becomes unknown retryable`() = runTest {
        val fixture = setup()
        fixture.generator.streamStarted = true
        fixture.generator.fallbackFailure = TrpgSingleRequestException("TRANSPORT_FAILED")
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId, runnerId = "runner-1") as TrpgTurnOutcome.Failed

        assertEquals("RETRYABLE_FAILED", outcome.phase)
        assertEquals("UNKNOWN_AFTER_STREAM", outcome.errorCode)
        assertEquals(1, fixture.generator.dispatchCalls)
        assertEquals("UNKNOWN", fixture.repository.attempts.values.single().state)
        assertNull(fixture.repository.getCommit("save-1", 1))
    }

    @Test
    fun `turn attempt budget blocks a ninth physical call`() = runTest {
        val fixture = setup()
        fixture.generator.fallbackFailure = TrpgSingleRequestException("HTTP_500")
        val submitted = submit(fixture)
        repeat(4) {
            val outcome = run(fixture, submitted.turn.turnId, runnerId = "runner-$it")
                as TrpgTurnOutcome.Failed
            assertEquals("RETRYABLE_FAILED", outcome.phase)
        }
        assertEquals(8, fixture.generator.dispatchCalls)
        assertEquals(8, fixture.repository.attempts.size)
        val fifth = run(fixture, submitted.turn.turnId, runnerId = "runner-final") as TrpgTurnOutcome.Failed
        assertEquals("RETRYABLE_FAILED", fifth.phase)
        assertEquals("ATTEMPT_LIMIT_REACHED", fifth.errorCode)
        assertEquals(8, fixture.generator.dispatchCalls)
        assertEquals(8, fixture.repository.attempts.size)
    }

    @Test
    fun `turn token budget blocks the next reservation`() = runTest {
        val largeState = """{"locationId":"${"a".repeat(48_000)}","playNo":0}"""
        val fixture = setup(stateJson = largeState)
        fixture.generator.fallbackFailure = TrpgSingleRequestException("HTTP_500")
        val submitted = submit(fixture)
        val first = run(fixture, submitted.turn.turnId, runnerId = "runner-1") as TrpgTurnOutcome.Failed
        assertEquals("RETRYABLE_FAILED", first.phase)
        assertEquals(2, fixture.generator.dispatchCalls)
        val second = run(fixture, submitted.turn.turnId, runnerId = "runner-2") as TrpgTurnOutcome.Failed
        assertEquals("RETRYABLE_FAILED", second.phase)
        assertEquals("TURN_TOKEN_BUDGET", second.errorCode)
        assertEquals(2, fixture.generator.dispatchCalls)
        assertEquals(2, fixture.repository.attempts.size)
    }

    @Test
    fun `lease lost during dispatch stops settle and commit`() = runTest {
        val fixture = setup()
        val submitted = submit(fixture)
        fixture.generator.enqueueAction {
            val current = fixture.repository.turns.getValue(submitted.turn.turnId)
            fixture.repository.turns[submitted.turn.turnId] = current.copy(runEpoch = current.runEpoch + 1)
            scriptedResponse(responseId = "stale-response")
        }
        val outcome = run(fixture, submitted.turn.turnId) as TrpgTurnOutcome.Failed
        assertEquals("LEASE_LOST", outcome.errorCode)
        assertNull(fixture.repository.getCommit("save-1", 1))
        assertEquals("DISPATCHED", fixture.repository.attempts.values.single().state)
        val recovered = fixture.service.recoverInterrupted("save-1")
        assertEquals("INTERRUPTED", recovered.phase)
        assertEquals(1, recovered.unknownAttemptCount)
        assertEquals("UNKNOWN", fixture.repository.attempts.values.single().state)
    }

    @Test
    fun `route drift stops before any provider dispatch`() = runTest {
        val fixture = setup()
        val submitted = submit(fixture)
        val drifted = resolvedRoute(routeSnapshot(apiModelId = "model-2"))
        val outcome = run(fixture, submitted.turn.turnId, route = drifted) as TrpgTurnOutcome.Failed
        assertEquals("ROUTE_DRIFT", outcome.phase)
        assertEquals("ROUTE_DRIFT", outcome.errorCode)
        assertEquals(0, fixture.generator.dispatchCalls)
        assertEquals("ROUTE_DRIFT", fixture.repository.turns.getValue(submitted.turn.turnId).phase)
        assertNull(fixture.repository.getCommit("save-1", 1))
    }

    @Test
    fun `cancellation preserves committed content and recovery resumes the turn`() = runTest {
        val fixture = setup()
        fixture.generator.enqueue(scriptedResponse(responseId = "plan-1"))
        fixture.generator.enqueue(scriptedResponse(responseId = "narrate-1", text = "第一回合完成。"))
        val firstSubmit = submit(fixture, actionId = "action-1", text = "观察房间")
        val first = run(fixture, firstSubmit.turn.turnId) as TrpgTurnOutcome.Committed
        assertEquals(1, first.commitSequence)

        val secondSubmit = submit(fixture, actionId = "action-2", text = "继续探索")
        fixture.generator.enqueueCancellation()
        var cancelled = false
        try {
            run(fixture, secondSubmit.turn.turnId, runnerId = "runner-2")
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(1, fixture.repository.save!!.headSeq)
        assertNotNull(fixture.repository.getCommit("save-1", 1))
        assertNull(fixture.repository.getCommit("save-1", 2))
        assertEquals("继续探索", fixture.repository.getLatestDraft("save-1")!!.text)
        val interrupted = fixture.repository.getTurn(secondSubmit.turn.turnId)!!
        assertEquals("INTERRUPTED", interrupted.phase)
        val attempt = fixture.repository.getProviderAttempts("TURN:${interrupted.turnId}", 0).single()
        assertEquals("UNKNOWN", attempt.state)

        fixture.generator.enqueue(scriptedResponse(responseId = "resume-plan"))
        fixture.generator.enqueue(scriptedResponse(responseId = "resume-narrate", text = "恢复后完成。"))
        val resumed = run(fixture, interrupted.turnId, runnerId = "runner-3")
        assertTrue(resumed is TrpgTurnOutcome.Committed)
        assertEquals(2, (resumed as TrpgTurnOutcome.Committed).commitSequence)
        assertEquals(2, fixture.repository.save!!.headSeq)
        assertNotNull(fixture.repository.getCommit("save-1", 2))
        assertEquals("恢复后完成。", resumed.narration.body)
    }

    @Test
    fun `sealed tool execution is replayed without invoking the host twice`() = runTest {
        val fixture = setup()
        val submitted = submit(fixture)
        fixture.generator.enqueue(
            scriptedResponse(
                responseId = "plan-tool",
                finishReason = "tool_calls",
                toolCalls = listOf(scriptedToolCall()),
            )
        )
        fixture.generator.enqueueCancellation()
        var cancelled = false
        try {
            run(fixture, submitted.turn.turnId, runnerId = "runner-1")
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(1, fixture.toolHost.readCalls)
        assertEquals("INTERRUPTED", fixture.repository.getTurn(submitted.turn.turnId)!!.phase)
        assertEquals(1, fixture.repository.tools.size)

        fixture.generator.enqueue(scriptedResponse(responseId = "plan-stop"))
        fixture.generator.enqueue(scriptedResponse(responseId = "narrate", text = "调查结束。"))
        val resumed = run(fixture, submitted.turn.turnId, runnerId = "runner-2")
        assertTrue(resumed is TrpgTurnOutcome.Committed)
        assertEquals(1, fixture.toolHost.readCalls)
        assertEquals(1, fixture.repository.tools.size)
        assertEquals("SUCCEEDED", fixture.repository.tools.values.single().status)
        assertEquals(1, (resumed as TrpgTurnOutcome.Committed).commitSequence)
    }

    @Test
    fun `unsafe model prose falls back to the template bound to public facts`() = runTest {
        val fixture = setup()
        fixture.generator.enqueue(scriptedResponse(responseId = "plan-1"))
        fixture.generator.enqueue(
            scriptedResponse(responseId = "narrate-unsafe", text = "<script>alert(1)</script>")
        )
        val submitted = submit(fixture, text = "调查房间")
        val outcome = run(fixture, submitted.turn.turnId)
        assertTrue(outcome is TrpgTurnOutcome.Committed)
        val narration = (outcome as TrpgTurnOutcome.Committed).narration
        assertEquals(TrpgNarrationEnvelopeV1.MODE_FALLBACK, narration.mode)
        assertEquals("local-fallback-v1", narration.templateId)
        assertTrue(narration.body.contains("调查房间"))
        assertTrue(narration.publicFactsDigestHex.length == 64)
        assertEquals(narration.publicFactsDigestHex, narration.publicFactsDigestHex.lowercase())
    }

    @Test
    fun `patch over eight KiB is replaced by a checkpoint snapshot`() = runTest {
        val largePatch = """{"schemaVersion":1,"kind":"state-patch","ops":["${"x".repeat(9_000)}"]}"""
        val delegate = TestTrpgWorldReducer()
        val reducer = object : TrpgWorldReducer {
            override suspend fun reduce(input: TrpgReduceInput): TrpgWorldPlanV1 =
                delegate.reduce(input).copy(statePatchJson = largePatch)

            override fun publicResult(plan: TrpgWorldPlanV1, receipts: List<TrpgToolReceiptView>): String =
                delegate.publicResult(plan, receipts)

            override fun fallbackNarrationTemplate(plan: TrpgWorldPlanV1): TrpgNarrationTemplate =
                delegate.fallbackNarrationTemplate(plan)
        }
        val fixture = setup(reducer = reducer)
        fixture.generator.enqueue(scriptedResponse(responseId = "plan-1"))
        fixture.generator.enqueue(scriptedResponse(responseId = "narrate-1", text = "完成。"))
        val submitted = submit(fixture)
        val outcome = run(fixture, submitted.turn.turnId)
        assertTrue(outcome is TrpgTurnOutcome.Committed)
        val commit = fixture.repository.getCommit("save-1", 1)!!
        assertNull(commit.patchJson)
        assertNotNull(fixture.repository.getSnapshot("save-1", 1))
    }

    @Test
    fun `route secret never appears in route string representation`() {
        val route = resolvedRoute()
        val text = route.toString()
        assertTrue(!text.contains("secret-key-1"))
        assertTrue(!text.contains("secret-key-2"))
        assertTrue(text.contains("keyCount=2"))
    }
}
