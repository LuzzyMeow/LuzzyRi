package me.rerere.rikkahub

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteActivityColdStartTest {
    @Test
    fun launcherIntentDoesNotBlockColdStartResolution() {
        assertFalse(shouldQueueIntentUntilNavigationReady("android.intent.action.MAIN", false))
    }

    @Test
    fun explicitNavigationIntentsWaitForTheNavigationStack() {
        assertTrue(shouldQueueIntentUntilNavigationReady(null, true))
        assertTrue(shouldQueueIntentUntilNavigationReady("me.rerere.rikkahub.action.TRANSLATE", false))
        assertTrue(shouldQueueIntentUntilNavigationReady("android.intent.action.SEND", false))
        assertTrue(shouldQueueIntentUntilNavigationReady("android.intent.action.SEND_MULTIPLE", false))
        assertTrue(shouldQueueIntentUntilNavigationReady("android.intent.action.PROCESS_TEXT", false))
    }
}
