package me.rerere.rikkahub.utils.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class UpdateSegmentProtocolTest {
    @Test
    fun smallFileUsesSingleSegment() {
        val plan = UpdateSegmentPlan.plan(512 * 1024L)!!
        assertEquals(1, plan.size)
        assertEquals(0L, plan.first().start)
        assertEquals(512 * 1024L - 1L, plan.first().endInclusive)
    }

    @Test
    fun largeFileSplitsIntoFourBalancedSegmentsCoveringWholeFile() {
        val total = 156_409_145L
        val plan = UpdateSegmentPlan.plan(total)!!
        assertEquals(4, plan.size)
        assertEquals(0L, plan.first().start)
        assertEquals(total - 1L, plan.last().endInclusive)
        assertTrue(UpdateSegmentPlan.mergeSegments(plan, total))
        for (i in 0 until plan.size - 1) {
            assertEquals(plan[i].endInclusive + 1L, plan[i + 1].start)
        }
        val sizes = plan.map { it.endInclusive - it.start + 1L }
        assertTrue(sizes.max() - sizes.min() <= 1L)
    }

    @Test
    fun unknownSizeYieldsNullPlan() {
        assertNull(UpdateSegmentPlan.plan(0L))
        assertNull(UpdateSegmentPlan.plan(-1L))
    }

    @Test
    fun mergeRejectsGapsAndShortCoverage() {
        val total = 10L
        val gap = listOf(
            UpdateSegmentState(0, 0L, 3L),
            UpdateSegmentState(1, 5L, 9L),
        )
        assertFalse(UpdateSegmentPlan.mergeSegments(gap, total))
        val short = listOf(UpdateSegmentState(0, 0L, 8L))
        assertFalse(UpdateSegmentPlan.mergeSegments(short, total))
    }

    @Test
    fun acceptsPartialRequiresExactStartEndAndMatchingTotal() {
        val segment = UpdateSegmentState(1, 100L, 199L, position = 120L)
        assertTrue(
            UpdateSegmentPlan.acceptsPartial(
                segment,
                UpdateResumeProtocol.ContentRange(120L, 199L, 400L),
            )
        )
        assertFalse(
            UpdateSegmentPlan.acceptsPartial(
                segment,
                UpdateResumeProtocol.ContentRange(100L, 199L, 400L),
            )
        )
        assertFalse(
            UpdateSegmentPlan.acceptsPartial(
                segment,
                UpdateResumeProtocol.ContentRange(120L, 198L, 400L),
            )
        )
        assertTrue(
            UpdateSegmentPlan.acceptsPartial(
                segment,
                UpdateResumeProtocol.ContentRange(120L, 199L, 400L),
                expectedTotal = 400L,
            )
        )
        assertFalse(
            UpdateSegmentPlan.acceptsPartial(
                segment,
                UpdateResumeProtocol.ContentRange(120L, 199L, 401L),
                expectedTotal = 400L,
            )
        )
        assertFalse(UpdateSegmentPlan.acceptsPartial(segment, null))
    }

    @Test
    fun downloadedBytesReflectsPartialProgress() {
        val plan = listOf(
            UpdateSegmentState(0, 0L, 99L, position = 100L),
            UpdateSegmentState(1, 100L, 199L, position = 150L),
            UpdateSegmentState(2, 200L, 299L, position = 200L),
        )
        assertEquals(150L, UpdateSegmentPlan.downloadedBytes(plan))
        assertEquals(0L, plan[0].remaining)
        assertEquals(50L, plan[1].remaining)
        assertTrue(plan[0].complete)
        assertFalse(plan[1].complete)
    }

    @Test
    fun aggregatorAccumulatesAndReportsTotal() {
        var now = 0L
        val aggregator = UpdateProgressAggregator(0L, 1000L) { now }
        aggregator.add(100)
        now = 1_000L
        aggregator.add(400)
        val (bytes, speed) = aggregator.snapshot()
        assertEquals(500L, bytes)
        assertEquals(1000L, aggregator.total())
        assertTrue(speed > 0L)
    }

    @Test
    fun speedEstimatorIsSafeUnderConcurrentSegmentWorkers() {
        val estimator = DownloadSpeedEstimator()
        estimator.reset(0L, 0L)
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val failed = AtomicBoolean(false)
        repeat(threads) { worker ->
            pool.execute {
                try {
                    start.await()
                    var bytes = worker * 1_000L
                    for (step in 1..20_000) {
                        bytes += 1L
                        estimator.onSample(step.toLong(), bytes)
                        estimator.bytesPerSecond(step.toLong())
                    }
                } catch (_: Throwable) {
                    failed.set(true)
                }
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertFalse(failed.get())
    }
}
