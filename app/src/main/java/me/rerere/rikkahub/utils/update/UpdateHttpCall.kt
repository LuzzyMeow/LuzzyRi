package me.rerere.rikkahub.utils.update

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.io.IOException

/** Keep cancellation attached through the body read, even while a mirror is stalled. */
internal suspend fun Call.consumeUpdateResponse(consume: suspend (Response) -> Unit) {
    withContext(Dispatchers.IO) {
        val transfer = coroutineContext.job
        val abort = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!transfer.isActive) this@consumeUpdateResponse.cancel()
            }
        }
        try {
            ensureActive()
            execute().use { consume(it) }
        } catch (e: IOException) {
            // OkHttp interrupts a blocking socket read by throwing IOException.
            ensureActive()
            throw e
        } finally {
            abort.cancel()
        }
    }
}
