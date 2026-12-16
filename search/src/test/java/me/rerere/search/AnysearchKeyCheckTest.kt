package me.rerere.search

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class AnysearchKeyCheckTest {
    @Test
    fun `discovery 200 is accepted only with a configured key`() = runBlocking {
        val options = SearchServiceOptions.AnysearchOptions(apiKey = "  qa-synthetic-key  ")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("https://api.anysearch.com/v1/sub-domains?domain=general", request.url.toString())
            val status = when (request.header("Authorization")) {
                null, "Bearer qa-synthetic-key" -> 200
                else -> 401
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message("synthetic response")
                .body((if (status == 200) "{\"code\":0}" else "{\"code\":-1}").toResponseBody())
                .build()
        }.build()
        assertEquals(AnysearchKeyCheckResult.Success, AnysearchSearchService.checkApiKey(options, client))
        assertEquals(
            AnysearchKeyCheckResult.Failure(AnysearchKeyCheckIssue.UNAUTHORIZED, 401),
            AnysearchSearchService.checkApiKey(options.copy(apiKey = "qa-invalid"), client),
        )
        assertEquals(
            AnysearchKeyCheckResult.Failure(AnysearchKeyCheckIssue.MISSING_KEY),
            AnysearchSearchService.checkApiKey(options.copy(apiKey = " "), client),
        )
    }
}
