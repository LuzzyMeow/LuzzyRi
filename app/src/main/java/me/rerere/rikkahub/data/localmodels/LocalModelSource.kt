package me.rerere.rikkahub.data.localmodels

/** 用户为搜索和下载选定的来源。 */
enum class LocalModelSource {
    HF_MIRROR,
    HUGGINGFACE,
    MODEL_SCOPE,
    ;

    companion object {
        /** 只尝试选择的来源。null 表示没有已选来源。 */
        fun orderFor(preferred: LocalModelSource?): List<LocalModelSource> =
            preferred?.let(::listOf).orEmpty()
    }
}

/** 该条目在指定源上的下载 URL；该源没有可核实地址时为 null。 */
fun LocalModelEntry.urlFor(source: LocalModelSource): String? = when (source) {
    LocalModelSource.HF_MIRROR -> hfMirrorUrl()
    LocalModelSource.HUGGINGFACE -> huggingFaceUrl()
    LocalModelSource.MODEL_SCOPE -> modelScopeUrl()
}

/**
 * 按选择的来源展开成 URL；该条目没有这个来源的地址时不生成候选。
 */
fun LocalModelEntry.downloadTargets(preferred: LocalModelSource? = null): List<Pair<LocalModelSource, String>> {
    val seen = HashSet<String>()
    return LocalModelSource.orderFor(preferred).mapNotNull { source ->
        val url = urlFor(source) ?: return@mapNotNull null
        if (!seen.add(url)) null else source to url
    }
}
