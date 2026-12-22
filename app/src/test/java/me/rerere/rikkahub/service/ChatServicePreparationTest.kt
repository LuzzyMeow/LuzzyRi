package me.rerere.rikkahub.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatServicePreparationTest {
    @Test
    fun preparation_runs_off_caller_thread_and_keeps_call_order() = runTest {
        val callerThread = Thread.currentThread()
        val sequence = mutableListOf<String>()

        val context = prepareChatRequestOnDefault {
            sequence += "context"
            assertNotEquals(callerThread, Thread.currentThread())
            "turn"
        }
        val agent = prepareChatRequestOnDefault {
            sequence += context
            "agent"
        }
        sequence += agent

        assertEquals(listOf("context", "turn", "agent"), sequence)
    }

    @Test
    fun parent_cancellation_cancels_suspended_preparation() = runTest {
        val enteredPreparation = CompletableDeferred<Unit>()
        var preparationFinallyRan = false
        val preparation = async {
            prepareChatRequestOnDefault {
                try {
                    enteredPreparation.complete(Unit)
                    CompletableDeferred<Unit>().await()
                } finally {
                    preparationFinallyRan = true
                }
            }
        }

        enteredPreparation.await()
        preparation.cancelAndJoin()

        assertTrue(preparation.isCancelled)
        assertTrue(preparationFinallyRan)
    }
}
