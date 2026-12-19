package me.rerere.rikkahub.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
enum class UiScriptVariableMode {
    @SerialName("main_model")
    MAIN_MODEL,

    @SerialName("analysis_model")
    ANALYSIS_MODEL,
}

@Serializable
data class UiScriptSettings(
    val enabled: Boolean = true,
    val variableSystemEnabled: Boolean = true,
    val variableMode: UiScriptVariableMode = UiScriptVariableMode.MAIN_MODEL,
    val variableAnalysisModelId: Uuid? = null,
    val autoRetryOnParseError: Boolean = true,
    val maxAutoRetryCount: Int = 1,
    val enableBackgroundEmbed: Boolean = true,
    val enableAudioAssets: Boolean = true,
    val enableLuaTriggers: Boolean = true,
    val enableInteractiveHtml: Boolean = true,
) {
    fun normalized(): UiScriptSettings = copy(
        maxAutoRetryCount = maxAutoRetryCount.coerceIn(0, 3),
    )
}

@Serializable
enum class UiScriptRegexType {
    @SerialName("editinput")
    EDIT_INPUT,

    @SerialName("editoutput")
    EDIT_OUTPUT,

    @SerialName("editprocess")
    EDIT_PROCESS,

    @SerialName("editdisplay")
    EDIT_DISPLAY,
}

@Serializable
data class UiScriptRegexRule(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val enabled: Boolean = true,
    val type: UiScriptRegexType = UiScriptRegexType.EDIT_DISPLAY,
    val pattern: String = "",
    val replacement: String = "",
    val flags: String = "g",
    val ableFlag: Boolean = false,
)

@Serializable
data class UiScriptVariableField(
    val key: String,
    val label: String = "",
    val type: String = "string",
    val defaultValue: String = "",
    val description: String = "",
)

@Serializable
data class UiScriptAsset(
    val name: String,
    val mimeType: String = "image/webp",
    // 相对于 filesDir 的路径，导入时把角色卡里的资源解出来落盘
    val relativePath: String = "",
)

@Serializable
data class UiScript(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val description: String = "",
    val enabled: Boolean = true,
    // 管理工具写入时递增；旧数据缺字段时按 1 处理
    val revision: Long = 1L,
    // 内置或系统生成的脚本不可由模型改写
    val readOnly: Boolean = false,
    // 注入聊天背景的 HTML/CSS，支持 {{raw::资源名}} / {{img::资源名}} / {{audio::资源名}} / {{bg::资源名}}
    val backgroundHtml: String = "",
    val variablePrompt: String = "",
    val variableSchemaJson: String = "",
    val defaultVariables: Map<String, String> = emptyMap(),
    val variableFields: List<UiScriptVariableField> = emptyList(),
    val regexRules: List<UiScriptRegexRule> = emptyList(),
    val triggerLuaCode: String = "",
    val triggerLuaStoragePath: String? = null,
    val assets: List<UiScriptAsset> = emptyList(),
    // CharX 原始包与资源索引，几百 MB 的立绘不能全部解压，按需从这里取
    val sourceArchivePath: String? = null,
    val assetIndexPath: String? = null,
    val sourceFormat: String = "custom",
) {
    // 角色卡常带数百个资源，WebView 每次请求都线性扫描 assets 会把滚动拖慢
    private val assetsByName: Map<String, UiScriptAsset> by lazy {
        assets.associateBy { it.name }
    }
    private val assetsByStem: Map<String, UiScriptAsset> by lazy {
        buildMap {
            assets.forEach { asset ->
                val dot = asset.name.lastIndexOf('.')
                if (dot > 0) putIfAbsent(asset.name.substring(0, dot), asset)
            }
        }
    }

    fun asset(name: String): UiScriptAsset? =
        assetsByName[name] ?: assetsByStem[name]
}
