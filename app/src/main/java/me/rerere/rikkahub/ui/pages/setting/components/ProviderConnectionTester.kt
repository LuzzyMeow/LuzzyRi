package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.local.InstalledLocalModel
import me.rerere.ai.provider.providers.local.InstalledLocalModelResolver
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.cosineSimilarity
import me.rerere.rikkahub.ui.components.ai.ModelSelector
import me.rerere.rikkahub.ui.theme.extendColors
import me.rerere.rikkahub.utils.UiState
import org.koin.compose.koinInject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

// 本地嵌入测试的通过条件：L2 范数接近 1，同一文本两次余弦接近 1
private const val LOCAL_EMBEDDING_NORM_TOLERANCE = 0.01f
private const val LOCAL_EMBEDDING_COSINE_MIN = 0.99f

// 本地模型默认选 Qwen3.5 2B（聊天）和 Qwen3 Embedding 0.6B（嵌入）
internal const val LOCAL_CHAT_MODEL_ID = "qwen3.5-2b-gguf"
internal const val LOCAL_EMBEDDING_MODEL_ID = "qwen3-embedding-0.6b-gguf"

internal fun InstalledLocalModel.matchesDefaultLocalChatModel(): Boolean = when {
    type != ModelType.CHAT -> false
    id.equals(LOCAL_CHAT_MODEL_ID, ignoreCase = true) -> true
    else -> displayName.foldedModelName().contains("qwen352b")
}

internal fun InstalledLocalModel.matchesDefaultLocalEmbeddingModel(): Boolean = when {
    type != ModelType.EMBEDDING -> false
    id.equals(LOCAL_EMBEDDING_MODEL_ID, ignoreCase = true) -> true
    else -> displayName.foldedModelName().contains("qwen3embedding06b")
}

internal fun pickDefaultLocalChatModel(models: List<InstalledLocalModel>): InstalledLocalModel? =
    models.firstOrNull { it.matchesDefaultLocalChatModel() }

internal fun pickDefaultLocalEmbeddingModel(models: List<InstalledLocalModel>): InstalledLocalModel? =
    models.firstOrNull { it.matchesDefaultLocalEmbeddingModel() }

private fun String.foldedModelName() = lowercase().filter { it.isLetterOrDigit() }

private fun formatScore(value: Float): String = String.format(Locale.US, "%.3f", value)

private fun InstalledLocalModel.toModel(): Model = Model(
    modelId = id,
    displayName = displayName,
    type = type,
)

// 只有 dialog 本身，开关由调用方持有：入口按钮所在的悬浮工具栏会在键盘弹出时移出 composition，
// 如果 dialog 挂在按钮下面，点模型搜索框弹出键盘就会把 dialog 连同 sheet 一起销毁
@Composable
fun ProviderConnectionTestDialog(
    internalProvider: ProviderSetting,
    onDismissRequest: () -> Unit,
) {
    val providerManager = koinInject<ProviderManager>()
    val resolver = koinInject<InstalledLocalModelResolver>()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val localProvider = (internalProvider as? ProviderSetting.OpenAI)
        ?.takeIf { it.backend == ProviderBackend.LOCAL_LLAMA_CPP }

    var model by remember(internalProvider) {
        mutableStateOf(internalProvider.models.firstOrNull { it.type == ModelType.CHAT })
    }
    var nonStreamingState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var streamingState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var toolsState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var embeddingState: UiState<String> by remember { mutableStateOf(UiState.Idle) }
    var streamingText by remember { mutableStateOf("") }
    var localChatModel by remember(internalProvider) { mutableStateOf<InstalledLocalModel?>(null) }
    var localEmbeddingModel by remember(internalProvider) { mutableStateOf<InstalledLocalModel?>(null) }

    // 本地后端不要求 API Key：按已安装模型匹配默认的聊天/嵌入模型，缺失时界面提示先安装
    LaunchedEffect(localProvider) {
        if (localProvider == null) return@LaunchedEffect
        val installed = runCatching { resolver.listInstalled() }.getOrDefault(emptyList())
        localChatModel = pickDefaultLocalChatModel(installed)
        localEmbeddingModel = pickDefaultLocalEmbeddingModel(installed)
    }

    fun resetStates() {
        nonStreamingState = UiState.Idle
        streamingState = UiState.Idle
        toolsState = UiState.Idle
        embeddingState = UiState.Idle
        streamingText = ""
    }

    suspend fun runLocalStreamingTest(providerSetting: ProviderSetting.OpenAI, chatModel: InstalledLocalModel) {
        streamingText = ""
        runCatching {
            streamingState = UiState.Loading
            val provider = providerManager.getProviderByType(providerSetting)
            // 短 prompt，收到首个文本就算通过并取消，不等整段生成完
            val firstText = provider.streamText(
                providerSetting = providerSetting,
                messages = listOf(
                    UIMessage.system("You are a helpful assistant."),
                    UIMessage.user("Say hi."),
                ),
                params = TextGenerationParams(
                    model = chatModel.toModel(),
                    maxTokens = 16,
                    reasoningLevel = ReasoningLevel.OFF,
                ),
            ).firstOrNull { it is StreamChunk.TextDelta } as? StreamChunk.TextDelta
                ?: error(context.getString(R.string.embed_check_stream_no_text))
            streamingText = context.getString(
                R.string.embed_check_stream_first_text,
                firstText.text.take(80),
            )
            streamingState = UiState.Success(streamingText)
        }.onFailure { streamingState = UiState.Error(it) }
    }

    suspend fun runLocalEmbeddingTest(
        providerSetting: ProviderSetting.OpenAI,
        embeddingModel: InstalledLocalModel?,
    ) {
        val embedding = embeddingModel ?: run {
            embeddingState = UiState.Error(
                IllegalStateException(context.getString(R.string.embed_check_local_embedding_missing))
            )
            return
        }
        runCatching {
            embeddingState = UiState.Loading
            val provider = providerManager.getProviderByType(providerSetting)
            val probe = "LuzzyRi local embedding self test"
            // 同一文本两次，顺带校验确定性（余弦≈1）
            val result = provider.generateEmbedding(
                providerSetting = providerSetting,
                params = EmbeddingGenerationParams(
                    model = embedding.toModel(),
                    input = listOf(probe, probe),
                ),
            )
            val vectors = result.embeddings.map { it.toFloatArray() }
            val first = vectors.firstOrNull()
                ?: error(context.getString(R.string.embed_check_local_embedding_missing))
            if (first.isEmpty()) {
                error(context.getString(R.string.embed_check_embedding_dimension_zero))
            }
            val norm = sqrt(first.fold(0.0) { acc, value -> acc + value.toDouble() * value }).toFloat()
            if (abs(norm - 1f) > LOCAL_EMBEDDING_NORM_TOLERANCE) {
                error(
                    context.getString(
                        R.string.embed_check_embedding_norm_failed,
                        formatScore(norm),
                    )
                )
            }
            val cosine = vectors.getOrNull(1)?.let { cosineSimilarity(first, it) }
            if (cosine == null || cosine < LOCAL_EMBEDDING_COSINE_MIN) {
                error(
                    context.getString(
                        R.string.embed_check_embedding_cosine_failed,
                        formatScore(cosine ?: -1f),
                    )
                )
            }
            embeddingState = UiState.Success(
                context.getString(
                    R.string.embed_check_embedding_result,
                    first.size,
                    formatScore(norm),
                    formatScore(cosine),
                )
            )
        }.onFailure { embeddingState = UiState.Error(it) }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(stringResource(R.string.setting_provider_page_test_connection))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (localProvider != null) {
                    LocalModelRow(
                        label = stringResource(R.string.embed_check_local_chat_model),
                        modelName = localChatModel?.displayName,
                        missingText = stringResource(R.string.embed_check_local_chat_missing),
                    )
                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_streaming),
                        state = streamingState,
                        resultText = streamingText
                    )
                    LocalModelRow(
                        label = stringResource(R.string.embed_check_local_embedding_model),
                        modelName = localEmbeddingModel?.displayName,
                        missingText = stringResource(R.string.embed_check_local_embedding_missing),
                    )
                    TestResultItem(
                        label = stringResource(R.string.embed_check_row_embedding),
                        state = embeddingState,
                        resultText = (embeddingState as? UiState.Success)?.data ?: ""
                    )
                } else {
                    ModelSelector(
                        modelId = model?.id,
                        providers = listOf(internalProvider),
                        type = ModelType.CHAT,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        model = it
                    }

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_non_streaming),
                        state = nonStreamingState,
                        resultText = (nonStreamingState as? UiState.Success)?.data ?: ""
                    )

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_streaming),
                        state = streamingState,
                        resultText = streamingText
                    )

                    TestResultItem(
                        label = stringResource(R.string.setting_provider_page_test_tool_call),
                        state = toolsState,
                        resultText = (toolsState as? UiState.Success)?.data ?: ""
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (localProvider != null) {
                        val chatModel = localChatModel ?: return@TextButton
                        resetStates()
                        scope.launch {
                            launch { runLocalStreamingTest(localProvider, chatModel) }
                            launch { runLocalEmbeddingTest(localProvider, localEmbeddingModel) }
                        }
                        return@TextButton
                    }
                    val testModel = model ?: return@TextButton
                    // 和聊天一致：模型设置了提供商重写时用重写后的配置（API Key、Base URL 等）发请求
                    val providerSetting = testModel.findProvider(listOf(internalProvider)) ?: internalProvider
                    val provider = providerManager.getProviderByType(providerSetting)
                    resetStates()
                    scope.launch {
                        launch {
                            runCatching {
                                nonStreamingState = UiState.Loading
                                val result = provider.generateText(
                                    providerSetting = providerSetting,
                                    messages = listOf(
                                        UIMessage.system("You are a helpful assistant"),
                                        UIMessage.user("hello"),
                                    ),
                                    params = TextGenerationParams(
                                        model = testModel,
                                        customHeaders = testModel.customHeaders,
                                        customBody = testModel.customBodies,
                                        reasoningLevel = ReasoningLevel.AUTO
                                    )
                                )
                                val text = result.message.parts
                                    .filterIsInstance<UIMessagePart.Text>()
                                    .joinToString("") { it.text }
                                nonStreamingState = UiState.Success(text)
                            }.onFailure { nonStreamingState = UiState.Error(it) }
                        }
                        launch {
                            runCatching {
                                streamingState = UiState.Loading
                                val flow = provider.streamText(
                                    providerSetting = providerSetting,
                                    messages = listOf(
                                        UIMessage.system("You are a helpful assistant"),
                                        UIMessage.user("hello"),
                                    ),
                                    params = TextGenerationParams(
                                        model = testModel,
                                        customHeaders = testModel.customHeaders,
                                        customBody = testModel.customBodies,
                                        reasoningLevel = ReasoningLevel.AUTO
                                    )
                                )
                                flow.collect { chunk ->
                                    if (chunk is StreamChunk.TextDelta) {
                                        streamingText += chunk.text
                                    }
                                }
                                streamingState = UiState.Success("")
                            }.onFailure { streamingState = UiState.Error(it) }
                        }
                        launch {
                            runCatching {
                                toolsState = UiState.Loading
                                val testTool = Tool(
                                    name = "get_current_time",
                                    description = "Get the current date and time.",
                                    execute = { emptyList() }
                                )
                                val result = provider.generateText(
                                    providerSetting = providerSetting,
                                    messages = listOf(
                                        UIMessage.system("You are a helpful assistant"),
                                        UIMessage.user("Use the get_current_time tool."),
                                    ),
                                    params = TextGenerationParams(
                                        model = testModel,
                                        tools = listOf(testTool),
                                        customHeaders = testModel.customHeaders,
                                        customBody = testModel.customBodies,
                                        reasoningLevel = ReasoningLevel.AUTO
                                    )
                                )
                                val message = result.message
                                val toolCall = message.parts
                                    .filterIsInstance<UIMessagePart.Tool>()
                                    .firstOrNull()
                                val resultText = if (toolCall != null) {
                                    context.getString(
                                        R.string.setting_provider_page_test_tool_called,
                                        toolCall.toolName,
                                        toolCall.input
                                    )
                                } else {
                                    val text = message.parts
                                        .filterIsInstance<UIMessagePart.Text>()
                                        .joinToString("") { it.text }
                                    context.getString(
                                        R.string.setting_provider_page_test_tool_not_called,
                                        text
                                    )
                                }
                                toolsState = UiState.Success(resultText)
                            }.onFailure { toolsState = UiState.Error(it) }
                        }
                    }
                }
            ) {
                Text(stringResource(R.string.setting_provider_page_test))
            }
        }
    )
}

@Composable
private fun LocalModelRow(
    label: String,
    modelName: String?,
    missingText: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(120.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = modelName ?: missingText,
            style = MaterialTheme.typography.bodySmall,
            color = if (modelName == null) MaterialTheme.extendColors.red6
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TestResultItem(
    label: String,
    state: UiState<String>,
    resultText: String
) {
    var showErrorSheet by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.width(120.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        when (state) {
            is UiState.Idle -> Text(
                text = "—",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            is UiState.Loading -> LinearWavyProgressIndicator(modifier = Modifier.weight(1f))
            is UiState.Success -> Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "✓",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.extendColors.green6
                )
                if (resultText.isNotBlank()) {
                    Text(
                        text = resultText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UiState.Error -> Text(
                text = state.error.message ?: "Error",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.extendColors.red6,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clickable { showErrorSheet = true }
            )
        }
    }

    if (showErrorSheet && state is UiState.Error) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
        val stackTrace = remember(state.error) {
            state.error.stackTraceToString()
        }
        ModalBottomSheet(
            onDismissRequest = { showErrorSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.8f)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = state.error.message ?: "Error",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.extendColors.red6
                )
                Text(
                    text = stackTrace,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
