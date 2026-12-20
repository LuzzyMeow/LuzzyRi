package me.rerere.rikkahub.utils.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.common.http.await
import me.rerere.rikkahub.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 拉取 Release 图文中的图片。
 *
 * 候选站点与 [UpdateUrlPolicy.releaseNoteImageCandidates] 完全一致：先按顺序轮换全部 GitHub
 * 镜像，全部失败后再回退 GitHub 直连；每次重定向都校验白名单，不接受 release 文本里的任意外链。
 */
class ReleaseNoteImageLoader(
    client: OkHttpClient,
) {
    private val httpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(IMAGE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun load(rawUrl: String, startIndex: Int = 0): Result<ReleaseNoteImage> =
        withContext(Dispatchers.IO) {
            val normalized = rawUrl.trim()
            if (normalized.isEmpty()) {
                return@withContext Result.failure(IOException("图片地址为空"))
            }
            synchronized(cache) {
                cache[normalized]?.let { return@withContext Result.success(it) }
            }
            val candidates = UpdateUrlPolicy.releaseNoteImageCandidates(normalized, startIndex)
            if (candidates.isEmpty()) {
                return@withContext Result.failure(IOException("图片不在允许的 Release 资产范围"))
            }
            var lastError: Throwable? = null
            for (candidate in candidates) {
                try {
                    val response = openResponse(candidate)
                    val image = response.use { resp ->
                        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                        val bytes = resp.body?.use { body ->
                            val declared = body.contentLength()
                            if (declared > MAX_IMAGE_BYTES) throw IOException("图片过大")
                            val source = body.source()
                            val out = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(8 * 1024)
                            var total = 0L
                            while (true) {
                                val read = source.read(buffer)
                                if (read == -1) break
                                total += read
                                if (total > MAX_IMAGE_BYTES) throw IOException("图片过大")
                                out.write(buffer, 0, read)
                            }
                            out.toByteArray()
                        } ?: throw IOException("图片内容为空")
                        if (bytes.isEmpty()) throw IOException("图片内容为空")
                        ReleaseNoteImage(
                            bytes = bytes,
                            source = UpdateUrlPolicy.sourceForDownloadUrl(resp.request.url.toString()),
                        )
                    }
                    synchronized(cache) {
                        cache[normalized] = image
                        cacheBytes += image.bytes.size.toLong()
                        while (cache.isNotEmpty() && (cache.size > MAX_CACHE_ENTRIES || cacheBytes > MAX_CACHE_BYTES)) {
                            val oldest = cache.keys.first()
                            cache.remove(oldest)?.let { cacheBytes -= it.bytes.size.toLong() }
                        }
                    }
                    return@withContext Result.success(image)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    lastError = t
                }
            }
            Result.failure(
                IOException(
                    "图片加载失败：${lastError?.message ?: "没有可用的镜像地址"}",
                    lastError,
                )
            )
        }

    private suspend fun openResponse(url: String): Response {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            if (!UpdateUrlPolicy.isAllowedDownloadRedirectUrl(current)) {
                throw IOException("图片地址不在允许范围")
            }
            val request = Request.Builder()
                .url(current)
                .get()
                .addHeader("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                .addHeader("User-Agent", "LuzzyRi ${BuildConfig.VERSION_NAME}")
                .build()
            val response = httpClient.newCall(request).await()
            if (response.code in 300..399 && response.code != 304) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) throw IOException("重定向缺少 Location")
                current = UpdateUrlPolicy.resolveRedirect(current, location)
                    ?: throw IOException("重定向地址无效")
            } else {
                return response
            }
        }
        throw IOException("重定向次数过多")
    }

    private companion object {
        const val TIMEOUT_SECONDS = 8L
        const val READ_TIMEOUT_SECONDS = 20L
        const val IMAGE_TIMEOUT_SECONDS = 30L
        const val MAX_REDIRECTS = 5
        const val MAX_CACHE_ENTRIES = 8
        const val MAX_CACHE_BYTES = 24L * 1024 * 1024
        const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
        val cache = object : LinkedHashMap<String, ReleaseNoteImage>(8, 0.75f, true) {}
        var cacheBytes = 0L
    }
}

class ReleaseNoteImage(
    val bytes: ByteArray,
    val source: String,
)
