package me.rerere.rikkahub.data.localmodels

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteModelCatalogTest {
    private fun response(request: Request, code: Int, text: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
        .body(text.toResponseBody()).build()

    @Test
    fun searchParsesSummaryAndEncodesQuery() {
        var requested: Request? = null
        val catalog = RemoteModelCatalog(OkHttpClient.Builder().addInterceptor { chain ->
            requested = chain.request()
            response(chain.request(), 200, """[{"id":"Acme/tiny","author":"Acme","sha":"summary-commit","downloads":45,"likes":8,"tags":["gguf","text-generation"],"lastModified":"2026-01-02","pipeline_tag":"text-generation","unknown":"ignored"}]""")
        }.build())
        val result = catalog.search("tiny model")
        assertEquals("Acme/tiny", result.single().id)
        assertEquals("Acme", result.single().author)
        assertEquals("tiny", result.single().name)
        assertEquals(45L, result.single().downloads)
        assertEquals("text-generation", result.single().pipelineTag)
        assertEquals("summary-commit", result.single().revision)
        assertEquals("tiny model", requested!!.url.queryParameter("search"))
        assertEquals("gguf", requested!!.url.queryParameter("filter"))
        assertEquals("30", requested!!.url.queryParameter("limit"))
    }

    @Test
    fun detailParsesFilesQuantLabelsAndToleratesMissingFields() {
        val body = """{"id":"Acme/model","modelId":"Acme/model","sha":"repo-commit","author":"Acme","downloads":12,"likes":3,"createdAt":"created","lastModified":"updated","tags":["gguf"],"cardData":{"license":"apache-2.0","readme":"# Model"},"siblings":[{"rfilename":"model-Q4_K_M.gguf","size":100,"lfs":{"oid":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":100}},{"rfilename":"model-IQ4_XS.gguf","size":80},{"rfilename":"model-UD-Q4_K_XL.gguf","size":70},{"rfilename":"config.json","size":1}]}"""
        val catalog = RemoteModelCatalog(OkHttpClient.Builder().addInterceptor { response(it.request(), 200, body) }.build())
        val detail = catalog.detail("Acme/model")!!
        assertEquals("# Model", detail.description)
        assertEquals("apache-2.0", detail.license)
        assertEquals(listOf("Q4_K_M", "IQ4_XS", "UD-Q4_K_XL"), detail.ggufFiles.map { it.quantLabel })
        assertEquals("a".repeat(64), detail.ggufFiles.first().sha256)
        assertEquals("repo-commit", detail.revision)
        assertNull(detail.ggufFiles[1].sha256)
        assertEquals(0L, detailForMissingFields().downloads)
        assertNull(detailForMissingFields().license)
    }

    private fun detailForMissingFields(): RemoteModelDetail = RemoteModelCatalog(
        OkHttpClient.Builder().addInterceptor { response(it.request(), 200, """{"id":"Only/model","siblings":[]}""") }.build(),
    ).detail("Only/model")!!

    @Test
    fun detailParsesRepositoryRevisionAndLfsSha256() {
        val body = """{"id":"Acme/model","sha":"repo-commit","author":"Acme","siblings":[{"rfilename":"model-Q4_K_M.gguf","size":100,"lfs":{"sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","size":100}}]}"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            if (path.endsWith("/api/models/Acme/model")) {
                response(chain.request(), 200, body)
            } else {
                response(chain.request(), 404, "")
            }
        }.build()
        val detail = RemoteModelCatalog(client).detail("Acme/model")!!
        assertEquals("repo-commit", detail.revision)
        assertEquals("a".repeat(64), detail.ggufFiles.single().sha256)
    }

    @Test
    fun authorAvatarUsesOrganizationAbsoluteUrlAndCachesIt() {
        var organizationCalls = 0
        var userCalls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            when {
                path.endsWith("/api/organizations/Org/avatar") -> {
                    organizationCalls++
                    response(chain.request(), 200, """{"avatarUrl":"https://cdn.example/avatars/org.png"}""")
                }
                else -> {
                    userCalls++
                    response(chain.request(), 200, """{"avatarUrl":"/avatars/org.svg"}""")
                }
            }
        }.build()
        val catalog = RemoteModelCatalog(client)
        assertEquals("https://cdn.example/avatars/org.png", catalog.authorAvatarUrl("Org"))
        assertEquals("https://cdn.example/avatars/org.png", catalog.authorAvatarUrl("Org"))
        assertEquals(1, organizationCalls)
        assertEquals(0, userCalls)
    }

    @Test
    fun authorAvatarFallsBackToUserOverviewAndResolvesRelativeUrl() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            if (path.endsWith("/api/organizations/User/avatar")) {
                response(chain.request(), 404, "")
            } else {
                response(chain.request(), 200, """{"avatarUrl":"/avatars/user.svg"}""")
            }
        }.build()
        assertEquals(
            "https://hf-mirror.com/avatars/user.svg",
            RemoteModelCatalog(client).authorAvatarUrl("User"),
        )
    }

    @Test
    fun authorAvatarReturnsNullWhenEveryEndpointFailsAndCachesTheFailure() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            response(chain.request(), 404, "")
        }.build()
        val catalog = RemoteModelCatalog(client)
        assertNull(catalog.authorAvatarUrl("Ghost"))
        val afterFirst = calls
        assertNull(catalog.authorAvatarUrl("Ghost"))
        // 失败结果在 TTL 内被缓存，第二次不再打网络。
        assertEquals(afterFirst, calls)
    }

    @Test
    fun authorAvatarFailureIsRetriedAfterTtlExpires() {
        var calls = 0
        var failing = true
        var now = 1_000_000L
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (failing) {
                response(chain.request(), 503, "")
            } else {
                response(chain.request(), 200, """{"avatarUrl":"/avatars/ok.svg"}""")
            }
        }.build()
        val catalog = RemoteModelCatalog(client) { now }

        assertNull(catalog.authorAvatarUrl("Retry"))
        // TTL 内仍是失败缓存，不发新请求。
        now += RemoteModelCatalog.AVATAR_FAILURE_TTL_MS / 2
        assertNull(catalog.authorAvatarUrl("Retry"))

        // 网络恢复 + TTL 过期：必须能重新拿到头像（原实现会永久返回 null）。
        failing = false
        now += RemoteModelCatalog.AVATAR_FAILURE_TTL_MS + 1
        assertEquals("https://hf-mirror.com/avatars/ok.svg", catalog.authorAvatarUrl("Retry"))
    }

    @Test
    fun invalidateAvatarForcesAFreshLookup() {
        var calls = 0
        var failing = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (failing) response(chain.request(), 404, "")
            else response(chain.request(), 200, """{"avatarUrl":"/avatars/fresh.svg"}""")
        }.build()
        val catalog = RemoteModelCatalog(client)

        assertNull(catalog.authorAvatarUrl("Fresh"))
        failing = false
        catalog.invalidateAvatar("Fresh")
        assertEquals("https://hf-mirror.com/avatars/fresh.svg", catalog.authorAvatarUrl("Fresh"))
    }

    @Test
    fun authorAvatarCandidatesStopsAfterTheFirstEndpointThatAnswers() {
        val seen = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val host = request.url.host
            val path = request.url.encodedPath
            seen += "$host$path"
            when {
                path.endsWith("/api/organizations/Org/avatar") ->
                    response(request, 200, """{"avatarUrl":"https://cdn.example/org.png"}""")
                path.endsWith("/api/users/Org/avatar") ->
                    response(request, 200, """{"avatarUrl":"https://cdn.example/org.png"}""")
                else -> response(request, 404, "")
            }
        }.build()

        val candidates = RemoteModelCatalog(client).authorAvatarCandidates("Org")

        assertEquals(listOf("https://cdn.example/org.png"), candidates)
        // 第一个接口（hf-mirror 的 org avatar）就给出了头像，必须立刻停：
        // 既不再问 hf-mirror 的其它路径，也绝不去碰国内不可达的 huggingface.co。
        assertEquals(listOf("hf-mirror.com/api/organizations/Org/avatar"), seen)
        assertFalse(
            "命中首个接口后不得再问 huggingface.co（每个请求约 20 秒才 Connection reset）",
            seen.any { it.startsWith("huggingface.co") },
        )
    }

    @Test
    fun modelScopeAvailabilityRequiresSuccessAndFilesAndIsCached() {
        var calls = 0
        var status = 200
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            response(chain.request(), status, """{"Data":{"Files":[{"Name":"model.gguf"}]}}""")
        }.build()
        val catalog = RemoteModelCatalog(client)
        assertTrue(catalog.probeModelScope("Acme/model"))
        status = 404
        assertTrue(catalog.probeModelScope("Acme/model"))
        assertEquals(1, calls)
        assertFalse(catalog.probeModelScope("Acme/missing"))
    }

    @Test
    fun detailLoadsReadmeWhenApiDoesNotIncludeItAndReadmeFailureIsEmpty() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            when {
                request.url.encodedPath.endsWith("/api/models/Org/model") -> response(request, 200, """{"id":"Org/model","siblings":[]}""")
                else -> response(request, 200, "# Fetched readme")
            }
        }.build()
        assertEquals("# Fetched readme", RemoteModelCatalog(client).detail("Org/model")!!.description)

        val failing = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath.endsWith("/api/models/Org/model")) {
                response(request, 200, """{"id":"Org/model","siblings":[]}""")
            } else {
                response(request, 503, "unavailable")
            }
        }.build()
        assertEquals("", RemoteModelCatalog(failing).detail("Org/model")!!.description)
    }

    // ------------------------------------------------------------ 源感知的搜索/详情

    @Test
    fun searchWithHuggingFaceSourceHitsHuggingFaceHost() {
        var requestedHost: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestedHost = chain.request().url.host
            response(
                chain.request(),
                200,
                """[{"id":"Acme/tiny","author":"Acme","downloads":7,"likes":1,"tags":["gguf"]}]""",
            )
        }.build()

        val result = RemoteModelCatalog(client).searchResult("tiny", source = LocalModelSource.HUGGINGFACE)

        assertEquals("huggingface.co", requestedHost)
        val ready = result as RemoteSearchResult.Ready
        assertEquals("Acme/tiny", ready.items.single().id)
        assertEquals(LocalModelSource.HUGGINGFACE, ready.items.single().source)
    }

    @Test
    fun searchDefaultSourceStaysOnMirror() {
        var requestedHost: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestedHost = chain.request().url.host
            response(chain.request(), 200, "[]")
        }.build()

        val result = RemoteModelCatalog(client).searchResult("anything")

        assertEquals("hf-mirror.com", requestedHost)
        // 空列表 != 不支持搜索：源能搜，只是没结果。
        assertTrue((result as RemoteSearchResult.Ready).items.isEmpty())
    }

    @Test
    fun allSourcesSupportSearch() {
        val catalog = RemoteModelCatalog(OkHttpClient.Builder().build())
        assertTrue(catalog.supportsSearch(LocalModelSource.MODEL_SCOPE))
        assertTrue(catalog.supportsSearch(LocalModelSource.HF_MIRROR))
        assertTrue(catalog.supportsSearch(LocalModelSource.HUGGINGFACE))
    }

    // ------------------------------------------------------------ ModelScope 搜索（PUT）

    private fun modelScopeSearchResponse(vararg models: String): String =
        """{"Code":200,"Data":{"FiledAgg":{},"Model":{"Models":[${models.joinToString(",")}],"TotalCount":${models.size}}}}"""

    private fun modelScopeModel(
        path: String,
        name: String,
        downloads: Long = 0,
        stars: Long = 0,
        tags: String = "\"gguf\"",
        libraries: String = "\"gguf\",\"pytorch\"",
        avatar: String? = "https://resouces.modelscope.cn/avatar/abc.png",
    ): String = buildString {
        append("""{"Path":"$path","Name":"$name","Downloads":$downloads,"Stars":$stars""")
        append(""","Tags":[$tags],"Libraries":[$libraries],"Revision":"master","LastUpdatedTime":1752602163""")
        if (avatar != null) append(""","Avatar":"$avatar"""")
        append("}")
    }

    @Test
    fun modelScopeSearchUsesPutJsonAndParsesSummaries() {
        var method: String? = null
        var url: String? = null
        var contentType: String? = null
        var body: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            method = request.method
            url = request.url.toString()
            contentType = request.body?.contentType()?.toString()
            body = request.body?.let { payload -> Buffer().also { payload.writeTo(it) }.readUtf8() }
            response(
                request,
                200,
                modelScopeSearchResponse(
                    modelScopeModel("Qwen", "Qwen3-Embedding-0.6B-GGUF", downloads = 62423, stars = 60),
                    // 非 GGUF 仓库要被客户端过滤掉（ModelScope 没有服务端 filter=gguf）。
                    modelScopeModel("Qwen", "Qwen3-Embedding-0.6B", downloads = 3706345, stars = 241, tags = "\"sentence-transformers\"", libraries = "\"pytorch\"", avatar = null),
                ),
            )
        }.build()

        val result = RemoteModelCatalog(client).searchResult("qwen3-embedding", source = LocalModelSource.MODEL_SCOPE)

        assertEquals("PUT", method)
        assertEquals("https://modelscope.cn/api/v1/dolphin/models", url)
        assertTrue(contentType!!.startsWith("application/json"))
        val sent = body!!
        assertTrue(sent.contains("\"PageSize\":40"))
        assertTrue(sent.contains("\"PageNumber\":1"))
        // Name 是「按词匹配」：补一个 gguf 词才能命中几乎全是 GGUF 的结果。
        assertTrue(sent.contains("\"Name\":\"qwen3-embedding gguf\""))
        assertTrue(sent.contains("\"SortBy\":\"DownloadsCount\""))

        val ready = result as RemoteSearchResult.Ready
        val item = ready.items.single()
        assertEquals("Qwen/Qwen3-Embedding-0.6B-GGUF", item.id)
        assertEquals("Qwen", item.author)
        assertEquals("Qwen3-Embedding-0.6B-GGUF", item.name)
        assertEquals(62423L, item.downloads)
        assertEquals(60L, item.likes)
        assertTrue(item.tags.contains("gguf"))
        assertTrue(item.tags.contains("pytorch"))
        assertEquals("2025-07-15T17:56:03Z", item.updatedAt)
        assertEquals("master", item.revision)
        assertEquals(LocalModelSource.MODEL_SCOPE, item.source)
        // 头像直接用响应里的 Avatar 字段（resouces.modelscope.cn，域名就是少一个 r）。
        assertEquals("https://resouces.modelscope.cn/avatar/abc.png", item.avatarUrl)
    }

    @Test
    fun modelScopeSearchEmptyResultIsReadyNotUnsupported() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 200, """{"Code":200,"Data":{"Model":{"Models":[],"TotalCount":0}}}""")
        }.build()
        val result = RemoteModelCatalog(client).searchResult("zzzz-no-such-model", source = LocalModelSource.MODEL_SCOPE)
        assertTrue(result is RemoteSearchResult.Ready)
        assertTrue((result as RemoteSearchResult.Ready).items.isEmpty())
        // 兼容旧签名也返回空列表，而不是抛错。
        assertTrue(RemoteModelCatalog(client).search("zzzz", source = LocalModelSource.MODEL_SCOPE).isEmpty())
    }

    @Test
    fun modelScopeSearchMapsSortKeysAndEncodesPaginationBody() {
        val bodies = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val payload = chain.request().body!!.let { Buffer().also { b -> it.writeTo(b) }.readUtf8() }
            bodies += payload
            response(chain.request(), 200, """{"Code":200,"Data":{"Model":{"Models":[],"TotalCount":0}}}""")
        }.build()
        val catalog = RemoteModelCatalog(client)

        // SortBy 只接受 DownloadsCount / StarsCount / GmtModified（其余值服务端 400）。
        catalog.searchResult("qwen", sort = "downloads", source = LocalModelSource.MODEL_SCOPE)
        catalog.searchResult("qwen", sort = "likes", source = LocalModelSource.MODEL_SCOPE)
        catalog.searchResult("qwen", sort = "lastModified", source = LocalModelSource.MODEL_SCOPE)
        catalog.searchResult("", source = LocalModelSource.MODEL_SCOPE)

        assertTrue(bodies[0].contains("\"SortBy\":\"DownloadsCount\""))
        assertTrue(bodies[1].contains("\"SortBy\":\"StarsCount\""))
        assertTrue(bodies[2].contains("\"SortBy\":\"GmtModified\""))
        // 空查询 = 浏览热门 GGUF：Name 直接用 gguf（与 HF filter=gguf 的空搜索对齐）。
        assertTrue(bodies[3].contains("\"Name\":\"gguf\""))
        assertEquals("gguf", catalog.modelScopeKeyword("   "))
        // 纯空白（含全角空格/制表符/换行）与空串一样回落到 gguf。
        assertEquals("gguf", catalog.modelScopeKeyword(""))
        assertEquals("gguf", catalog.modelScopeKeyword("\u3000\t \n"))
        // 用户自己写了 gguf 就不重复追加（大小写不敏感）。
        assertEquals("qwen GGUF", catalog.modelScopeKeyword("  qwen   GGUF "))
        // 词间连续空白（含全角空格、制表符）折叠为单个空格。
        assertEquals("qwen GGUF", catalog.modelScopeKeyword("qwen\u3000\tGGUF"))
        assertEquals("qwen qwen3 gguf", catalog.modelScopeKeyword("qwen \t\n qwen3"))
        assertEquals("qwen gguf", catalog.modelScopeKeyword("qwen"))
    }

    @Test
    fun modelScopeSearchFailureAndNonOkCodeAreFailedNotReady() {
        val http500 = RemoteModelCatalog(
            OkHttpClient.Builder().addInterceptor { chain -> response(chain.request(), 500, "boom") }.build(),
        )
        assertTrue(http500.searchResult("qwen", source = LocalModelSource.MODEL_SCOPE) is RemoteSearchResult.Failed)

        val badCode = RemoteModelCatalog(
            OkHttpClient.Builder().addInterceptor { chain ->
                response(chain.request(), 200, """{"Code":500,"Message":"busy"}""")
            }.build(),
        )
        assertTrue(badCode.searchResult("qwen", source = LocalModelSource.MODEL_SCOPE) is RemoteSearchResult.Failed)

        val malformed = RemoteModelCatalog(
            OkHttpClient.Builder().addInterceptor { chain -> response(chain.request(), 200, "<html>not json") }.build(),
        )
        assertTrue(malformed.searchResult("qwen", source = LocalModelSource.MODEL_SCOPE) is RemoteSearchResult.Failed)
    }

    @Test
    fun modelScopeDetailUsesAvatarField() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            when {
                path.endsWith("/api/v1/models/Acme/tiny") -> response(
                    chain.request(),
                    200,
                    """{"Code":200,"Data":{"Path":"Acme","Name":"tiny","Downloads":1,"Stars":2,"Avatar":"https://resouces.modelscope.cn/avatar/xyz.png"}}""",
                )
                else -> response(chain.request(), 200, """{"Code":200,"Data":{"Files":[]}}""")
            }
        }.build()
        val detail = RemoteModelCatalog(client).detail("Acme/tiny", LocalModelSource.MODEL_SCOPE)!!
        assertEquals("https://resouces.modelscope.cn/avatar/xyz.png", detail.avatarUrl)
    }

    @Test
    fun searchFailureIsDistinctFromEmptyResult() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 500, "boom")
        }.build()
        val result = RemoteModelCatalog(client).searchResult("tiny")
        assertTrue("请求失败不能伪装成空结果", result is RemoteSearchResult.Failed)
    }

    @Test
    fun detailWithHuggingFaceSourceUsesHuggingFaceHostAndTagsSource() {
        var requestedHost: String? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requestedHost = chain.request().url.host
            response(chain.request(), 200, """{"id":"Acme/model","sha":"commit","siblings":[]}""")
        }.build()

        val detail = RemoteModelCatalog(client).detail("Acme/model", LocalModelSource.HUGGINGFACE)!!

        assertEquals("huggingface.co", requestedHost)
        assertEquals(LocalModelSource.HUGGINGFACE, detail.source)
        assertEquals("commit", detail.revision)
    }

    @Test
    fun modelScopeDetailReadsDataFieldsAndRepoFiles() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            when {
                path.endsWith("/api/v1/models/Acme/tiny") -> response(
                    chain.request(),
                    200,
                    """{"Code":200,"Data":{"Path":"Acme","Name":"tiny","ReadMeContent":"# Tiny","License":"apache-2.0","Downloads":42,"Stars":5,"Tags":["gguf"],"Revision":"master","CreatedTime":1700000000,"LastUpdatedTime":1700003600}}""",
                )
                path.endsWith("/repo/files") -> response(
                    chain.request(),
                    200,
                    """{"Code":200,"Data":{"Files":[{"Path":"tiny-Q4_K_M.gguf","Size":100,"Sha256":"${"b".repeat(64)}"},{"Path":"README.md","Size":10}]}}""",
                )
                else -> response(chain.request(), 404, "")
            }
        }.build()

        val detail = RemoteModelCatalog(client).detail("Acme/tiny", LocalModelSource.MODEL_SCOPE)!!

        assertEquals("Acme/tiny", detail.id)
        assertEquals("Acme", detail.author)
        assertEquals("tiny", detail.name)
        assertEquals("# Tiny", detail.description)
        assertEquals("apache-2.0", detail.license)
        assertEquals(42L, detail.downloads)
        assertEquals(5L, detail.likes)
        assertEquals("master", detail.revision)
        assertEquals(LocalModelSource.MODEL_SCOPE, detail.source)
        val file = detail.ggufFiles.single()
        assertEquals("tiny-Q4_K_M.gguf", file.fileName)
        assertEquals(100L, file.byteSize)
        assertEquals("b".repeat(64), file.sha256)
        assertEquals("Q4_K_M", file.quantLabel)
        assertNotNull(detail.createdAt)
    }

    // ------------------------------------------------------------ 头像 CDN 镜像

    private fun offlineCatalog() = RemoteModelCatalog(
        OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 404, "")
        }.build(),
    )

    @Test
    fun avatarOnHuggingFaceCdnExpandsToMirrorFirstThenOriginal() {
        val catalog = offlineCatalog()
        val url = "https://cdn-avatars.huggingface.co/v1/production/uploads/63f2/abc-def.webp"

        assertEquals(
            listOf(
                "https://cdn-avatars.hf-mirror.com/v1/production/uploads/63f2/abc-def.webp",
                url,
            ),
            catalog.expandAvatarCandidates(url),
        )
    }

    @Test
    fun avatarOnOtherHostsIsNotRewritten() {
        val catalog = offlineCatalog()
        listOf(
            "https://cdn.example/avatars/org.png",
            "https://huggingface.co/avatars/user.svg",
            "https://cdn-avatars.hf-mirror.com/v1/production/uploads/63f2/abc.webp",
        ).forEach { url ->
            assertEquals("$url 不应被改写", listOf(url), catalog.expandAvatarCandidates(url))
        }
    }

    @Test
    fun avatarMirrorKeepsPathAndQueryCharacterForCharacter() {
        val catalog = offlineCatalog()
        // 大小写、百分号编码、多级路径、query 都必须逐字符保留（不能再 encode 一次）。
        val url = "https://cdn-avatars.huggingface.co/v1/production/uploads/AbC%2Fd/e-f_g.webp?x=1&y=a%20b"

        val (mirror, original) = catalog.expandAvatarCandidates(url)

        assertEquals(
            "https://cdn-avatars.hf-mirror.com/v1/production/uploads/AbC%2Fd/e-f_g.webp?x=1&y=a%20b",
            mirror,
        )
        assertEquals(url, original)
        // 逐字符一致：镜像地址就是「基址 + 原 URL 去掉 scheme://host」。
        assertEquals("https://cdn-avatars.hf-mirror.com" + url.removePrefix("https://cdn-avatars.huggingface.co"), mirror)
    }

    @Test
    fun avatarCandidatesPutMirrorFirstAndStopAtTheFirstHit() {
        val requested = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requested += "${request.url.host}${request.url.encodedPath}"
            when {
                // 组织与用户接口都给出同一个 cdn-avatars 地址：展开后是 2 条（镜像 + 原 CDN）。
                request.url.encodedPath.endsWith("/api/organizations/Org/avatar") ||
                    request.url.encodedPath.endsWith("/api/users/Org/avatar") ->
                    response(request, 200, """{"avatarUrl":"https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp"}""")
                else -> response(request, 404, "")
            }
        }.build()

        val candidates = RemoteModelCatalog(client).authorAvatarCandidates("Org")

        assertEquals(
            listOf(
                "https://cdn-avatars.hf-mirror.com/v1/production/uploads/1/a.webp",
                "https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp",
            ),
            candidates,
        )
        // 首个接口就成功，因此只发了一次请求，且是可达主机。
        assertEquals(listOf("hf-mirror.com/api/organizations/Org/avatar"), requested)
    }

    @Test
    fun singleAvatarUrlPrefersTheMirror() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 200, """{"avatarUrl":"https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp"}""")
        }.build()

        // 单值版本也必须给可用地址，否则其它调用方仍拿到国内打不开的 URL。
        assertEquals(
            "https://cdn-avatars.hf-mirror.com/v1/production/uploads/1/a.webp",
            RemoteModelCatalog(client).authorAvatarUrl("Org"),
        )
    }

    @Test
    fun mirrorAvatarIsCachedAsTheFirstCandidate() {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            response(chain.request(), 200, """{"avatarUrl":"https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp"}""")
        }.build()
        val catalog = RemoteModelCatalog(client)

        catalog.authorAvatarCandidates("Org")
        val afterFirst = calls
        // 成功结果长期缓存：再问一次不再打网络，且缓存里存的是展开后的首个（镜像）候选。
        assertEquals(
            listOf("https://cdn-avatars.hf-mirror.com/v1/production/uploads/1/a.webp"),
            catalog.authorAvatarCandidates("Org"),
        )
        assertEquals(afterFirst, calls)
        assertEquals(
            "https://cdn-avatars.hf-mirror.com/v1/production/uploads/1/a.webp",
            catalog.authorAvatarUrl("Org"),
        )
    }

    // ------------------------------------------------------------ 头像解析不再阻塞

    /**
     * 记录每一次头像请求的「主机 + 路径」，用来断言请求次数与顺序。
     * 只回答 [hitPathSuffix] 匹配的接口，其余一律 404。
     */
    private fun recordingCatalog(
        hitPathSuffix: String,
        seen: MutableList<String>,
    ) = RemoteModelCatalog(
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            seen += "${request.url.host}$path"
            if (path.endsWith(hitPathSuffix)) {
                response(request, 200, """{"avatarUrl":"https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp"}""")
            } else {
                response(request, 404, "")
            }
        }.build(),
    )

    @Test
    fun avatarResolutionStopsImmediatelyWhenTheFirstEndpointHits() {
        val seen = mutableListOf<String>()
        val catalog = recordingCatalog("/api/organizations/Org/avatar", seen)

        catalog.authorAvatarCandidates("Org")

        // 第一个接口（hf-mirror 的 org avatar）就成功：总共只发 1 个请求，没有任何后续接口。
        assertEquals(listOf("hf-mirror.com/api/organizations/Org/avatar"), seen)
    }

    @Test
    fun avatarResolutionFallsThroughToTheNextEndpointThenStops() {
        val seen = mutableListOf<String>()
        // 只有 user overview 有头像（audio-cpp 就是这样：org 返回 404，user overview 有）。
        val catalog = recordingCatalog("/api/users/Org/overview", seen)

        val candidates = catalog.authorAvatarCandidates("Org")

        assertEquals(
            listOf(
                "https://cdn-avatars.hf-mirror.com/v1/production/uploads/1/a.webp",
                "https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp",
            ),
            candidates,
        )
        // 前两个接口 404 后继续试，命中第三个就停；不再去问 huggingface.co。
        assertEquals(
            listOf(
                "hf-mirror.com/api/organizations/Org/avatar",
                "hf-mirror.com/api/users/Org/avatar",
                "hf-mirror.com/api/users/Org/overview",
            ),
            seen,
        )
        assertFalse("命中后不得再问 huggingface.co", seen.any { it.startsWith("huggingface.co") })
    }

    @Test
    fun avatarResolutionFallsBackToHuggingFaceOnlyWhenTheMirrorFailsCompletely() {
        val seen = mutableListOf<String>()
        // 只有 huggingface.co 的 org avatar 有头像：说明 hf-mirror 全灭时仍会回落到原主机。
        val catalog = RemoteModelCatalog(
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                seen += "${request.url.host}$path"
                if (request.url.host == "huggingface.co" && path.endsWith("/api/organizations/Org/avatar")) {
                    response(request, 200, """{"avatarUrl":"/avatars/hf.png"}""")
                } else {
                    response(request, 404, "")
                }
            }.build(),
        )

        assertEquals(
            listOf("https://huggingface.co/avatars/hf.png"),
            catalog.authorAvatarCandidates("Org"),
        )
        // 先穷尽 hf-mirror 的三个接口，再落到 huggingface.co 的第一个接口并停止。
        assertEquals(
            listOf(
                "hf-mirror.com/api/organizations/Org/avatar",
                "hf-mirror.com/api/users/Org/avatar",
                "hf-mirror.com/api/users/Org/overview",
                "huggingface.co/api/organizations/Org/avatar",
            ),
            seen,
        )
    }

    @Test
    fun avatarCandidatesReturnEmptyAndCacheTheFailureWhenEveryEndpointFails() {
        val seen = mutableListOf<String>()
        val catalog = recordingCatalog("/api/never-matches", seen)

        assertEquals(emptyList<String>(), catalog.authorAvatarCandidates("Ghost"))
        // 6 个接口全部试过（不能因为“首个成功即停”就跳过兜底主机）。
        assertEquals(6, seen.size)
        assertEquals(
            listOf(
                "hf-mirror.com/api/organizations/Ghost/avatar",
                "hf-mirror.com/api/users/Ghost/avatar",
                "hf-mirror.com/api/users/Ghost/overview",
                "huggingface.co/api/organizations/Ghost/avatar",
                "huggingface.co/api/users/Ghost/avatar",
                "huggingface.co/api/users/Ghost/overview",
            ),
            seen,
        )

        val afterFirst = seen.size
        // 失败缓存（AVATAR_FAILURE_TTL_MS）生效：第二次调用不再发任何请求。
        assertEquals(emptyList<String>(), catalog.authorAvatarCandidates("Ghost"))
        assertEquals(afterFirst, seen.size)
    }

    @Test
    fun avatarCandidatesAreMirrorFirstAndDeduplicatedToTwo() {
        val seen = mutableListOf<String>()
        val catalog = recordingCatalog("/api/organizations/Org/avatar", seen)

        val candidates = catalog.authorAvatarCandidates("Org")

        assertEquals(2, candidates.size)
        assertEquals("https://cdn-avatars.hf-mirror.com/v1/production/uploads/1/a.webp", candidates.first())
        assertEquals("https://cdn-avatars.huggingface.co/v1/production/uploads/1/a.webp", candidates.last())
        // 去重：镜像与原 CDN 地址不同，两条；且没有重复项。
        assertEquals(candidates.size, candidates.toSet().size)
    }

    @Test
    fun avatarRequestsUseTheShortTimeoutClientNotTheSharedOne() {
        // 模拟 DataSourceModule 的共享 client（connectTimeout = 20s、readTimeout = 10min）。
        val shared = OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.MINUTES)
            .build()
        val catalog = RemoteModelCatalog(shared)

        // 头像走派生 client：短连接/读/整体超时，避免 huggingface.co 的 20 秒连接超时。
        assertEquals(6_000, catalog.avatarClient.connectTimeoutMillis)
        assertEquals(8_000, catalog.avatarClient.readTimeoutMillis)
        assertEquals(10_000, catalog.avatarClient.callTimeoutMillis)
        // 派生 client 不修改共享 client（模型列表与下载仍用长超时）。
        assertEquals(20_000, shared.connectTimeoutMillis)
        assertEquals(600_000, shared.readTimeoutMillis)
    }
}
