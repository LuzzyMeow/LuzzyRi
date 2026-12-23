package me.rerere.rikkahub.ui.pages.setting

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingToolbarDefaults.ScreenOffset
import androidx.compose.material3.FloatingToolbarDefaults.floatingToolbarVerticalNestedScroll
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.toast.ToastType
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.ProviderKeyModelGroup
import me.rerere.ai.provider.ProviderProtocol
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.distinctByModelId
import me.rerere.ai.provider.filterByKeywords
import me.rerere.ai.provider.mergeModels
import me.rerere.ai.provider.providerKeyLabel
import me.rerere.ai.provider.supportsQuota
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Connect
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.FloppyDisk
import me.rerere.hugeicons.stroke.Package01
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Share01
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.hugeicons.stroke.Tools
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.account.preserveCredential
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.ai.ModelAbilityTag
import me.rerere.rikkahub.ui.components.ai.ModelModalityTag
import me.rerere.rikkahub.ui.components.ai.ModelSelector
import me.rerere.rikkahub.ui.components.ai.ModelTypeTag
import me.rerere.rikkahub.ui.components.ai.ProviderQuotaText
import me.rerere.rikkahub.ui.components.ai.showsChatMetadataTags
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.AutoAIIcon
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.ConnectedMultiChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.PagerTab
import me.rerere.rikkahub.ui.components.ui.PagerTabs
import me.rerere.rikkahub.ui.components.ui.ShareSheet
import me.rerere.rikkahub.ui.components.ui.SiliconFlowPowerByIcon
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.components.ui.TagType
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.components.ui.longPressReorder
import me.rerere.rikkahub.ui.components.ui.rememberShareSheetState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.hooks.useEditState
import me.rerere.rikkahub.ui.pages.assistant.detail.CustomBodies
import me.rerere.rikkahub.ui.pages.assistant.detail.CustomHeaders
import me.rerere.rikkahub.ui.pages.setting.components.ProviderConfigure
import me.rerere.rikkahub.ui.pages.setting.components.ProviderConnectionTestDialog
import me.rerere.rikkahub.ui.pages.setting.components.ModelPricingEditor
import me.rerere.rikkahub.ui.pages.setting.components.SettingProviderQuotaQuery
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.extendColors
import me.rerere.rikkahub.utils.UiState
import me.rerere.rikkahub.utils.formatNumber
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private enum class ProviderDetailTab(
    override val icon: ImageVector,
    @param:StringRes private val labelRes: Int,
) : PagerTab {
    CONFIG(HugeIcons.Tools, R.string.setting_provider_page_configuration),
    MODELS(HugeIcons.Package01, R.string.setting_provider_page_models),
    ADVANCED(HugeIcons.Settings03, R.string.setting_provider_page_advanced_settings);

    override val label: String
        @Composable get() = stringResource(labelRes)
}

internal enum class ModelFormTab(
    override val icon: ImageVector,
    @param:StringRes private val labelRes: Int,
) : PagerTab {
    BASIC(HugeIcons.Package01, R.string.setting_provider_page_basic_settings),
    ADVANCED(HugeIcons.Settings03, R.string.setting_provider_page_advanced_settings),
    BUILT_IN_TOOLS(HugeIcons.Tools, R.string.setting_page_built_in_tools);

    override val label: String
        @Composable get() = stringResource(labelRes)
}

/** 模型编辑弹层的页签：全部类型都保留既有页签集合（重排模型已移除，不再需要按类型过滤）。 */
internal fun modelFormTabsFor(type: ModelType): List<ModelFormTab> = ModelFormTab.entries

/** 文本模型的采样/上下文/能力字段只对 [ModelType.CHAT] 展示。 */
internal fun Model.showsChatModelSettings(): Boolean = type == ModelType.CHAT

internal fun Model.showsModelPricingSettings(): Boolean =
    type == ModelType.CHAT || type == ModelType.EMBEDDING

private val NewChatModelInputModalities = listOf(Modality.TEXT, Modality.IMAGE)
private val NewChatModelOutputModalities = listOf(Modality.TEXT)
private val NewChatModelAbilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING)
private const val NewChatModelContextLength = 1_000_000

/** 新增聊天模型统一套用当前默认能力；非聊天模型保持原值。 */
internal fun Model.withNewChatModelDefaults(): Model =
    if (type == ModelType.CHAT) {
        copy(
            inputModalities = NewChatModelInputModalities,
            outputModalities = NewChatModelOutputModalities,
            abilities = NewChatModelAbilities,
            contextLength = NewChatModelContextLength,
        )
    } else {
        this
    }

/** 新增模型切换类型时，只有切到聊天类型才套用聊天默认值。 */
internal fun Model.withNewModelType(type: ModelType): Model =
    if (this.type == type) this else copy(type = type).withNewChatModelDefaults()

/** 编辑已有模型时只切换类型，不覆盖用户保存的模态、能力和上下文配置。 */
internal fun Model.withSelectedModelType(type: ModelType, isEdit: Boolean): Model =
    if (isEdit) copy(type = type) else withNewModelType(type)

internal data class ProviderModelTypeGroup(
    val type: ModelType,
    val models: List<Model>,
)

/** 已配置模型按聊天、图像、嵌入分组；组内保留原有顺序，空分组不展示。 */
internal fun groupProviderModelsByType(models: List<Model>): List<ProviderModelTypeGroup> =
    ModelType.entries.mapNotNull { type ->
        models.filter { it.type == type }
            .takeIf { it.isNotEmpty() }
            ?.let { ProviderModelTypeGroup(type = type, models = it) }
    }

private const val ProviderModelReorderKeyPrefix = "model:"

internal fun providerModelReorderKey(model: Model): String =
    "$ProviderModelReorderKeyPrefix${model.id}"

internal data class ProviderModelReorder(
    val fromIndex: Int,
    val toIndex: Int,
)

/**
 * 把分组列表里拖拽项的 key 映射回原 [models] 下标。
 * 仅允许同类型模型互换，避免跨分组拖动破坏分组顺序。
 */
internal fun resolveProviderModelReorder(
    models: List<Model>,
    fromKey: Any?,
    toKey: Any?,
): ProviderModelReorder? {
    val fromIndex = models.indexOfFirst { providerModelReorderKey(it) == fromKey }
    val toIndex = models.indexOfFirst { providerModelReorderKey(it) == toKey }
    if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return null
    if (models[fromIndex].type != models[toIndex].type) return null
    return ProviderModelReorder(fromIndex = fromIndex, toIndex = toIndex)
}

@StringRes
private fun modelTypeLabelRes(type: ModelType): Int = when (type) {
    ModelType.CHAT -> R.string.setting_provider_page_chat_model
    ModelType.IMAGE -> R.string.setting_provider_page_image_model
    ModelType.EMBEDDING -> R.string.setting_provider_page_embedding_model
}

internal fun parsePositiveCompactionThreshold(value: String): Int? =
    value.toIntOrNull()?.takeIf { it > 0 }

private val allInputModalities = listOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO)

/**
 * 输入模态始终提供文本、图片、音频三项，不再按 provider 类型、后端或密钥协议门控。
 * 保留 provider 参数以兼容既有调用点；实际请求能力由各 provider 自行处理。
 */
@Suppress("UNUSED_PARAMETER")
internal fun selectableModelInputModalities(provider: ProviderSetting?): List<Modality> =
    allInputModalities

internal val selectableModelOutputModalities = listOf(Modality.TEXT, Modality.IMAGE)

/** 切换输入模态并按固定顺序去重；勾选 AUDIO 后保留，不再按 provider 剥离。 */
internal fun toggleModelInputModality(
    current: List<Modality>,
    modality: Modality,
    checked: Boolean,
): List<Modality> = allInputModalities.filter { option ->
    if (option == modality) checked else option in current
}

/** 切换输出模态；AUDIO 永远不作为输出模态。 */
internal fun toggleModelOutputModality(
    current: List<Modality>,
    modality: Modality,
    checked: Boolean,
): List<Modality> = selectableModelOutputModalities.filter { option ->
    if (option == modality) checked else option in current
}

@Composable
fun SettingProviderDetailPage(id: Uuid, vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val provider = settings.providers.find { it.id == id } ?: return
    val pager = rememberPagerState { ProviderDetailTab.entries.size }
    val toaster = LocalToaster.current
    val context = LocalContext.current

    val onEdit = { newProvider: ProviderSetting ->
        vm.updateSettings { latest ->
            latest.copy(
                providers = latest.providers.map {
                    if (newProvider.id == it.id) {
                        newProvider.preserveCredential(it)
                    } else {
                        it
                    }
                }
            )
        }
    }
    val onDelete = {
        vm.updateSettings { latest ->
            latest.copy(providers = latest.providers.filter { it.id != provider.id })
        }
        navController.popBackStack()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    BackButton()
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AutoAIIcon(provider.name, modifier = Modifier.size(22.dp))
                        Text(text = provider.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    // 账号型提供商离开账号就没法用，不提供分享
                    if (provider !is ProviderSetting.Account) {
                        val shareSheetState = rememberShareSheetState()
                        ShareSheet(shareSheetState)
                        IconButton(
                            onClick = {
                                shareSheetState.show(provider)
                            }
                        ) {
                            Icon(HugeIcons.Share01, null)
                        }
                    }
                }
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(it)
                .consumeWindowInsets(it)
        ) {
            PagerTabs(
                pagerState = pager,
                tabs = ProviderDetailTab.entries,
                modifier = Modifier.padding(vertical = 4.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            )

            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                when (ProviderDetailTab.entries[page]) {
                    ProviderDetailTab.CONFIG -> {
                        SettingProviderConfigPage(
                            provider = provider,
                            onEdit = {
                                onEdit(it)
                                toaster.show(
                                    context.getString(R.string.setting_provider_page_save_success),
                                    type = ToastType.Success
                                )
                            },
                            onDelete = {
                                onDelete()
                            }
                        )
                    }

                    ProviderDetailTab.MODELS -> {
                        SettingProviderModelPage(
                            provider = provider,
                            onEdit = onEdit
                        )
                    }

                    ProviderDetailTab.ADVANCED -> {
                        SettingProviderAdvancedPage(
                            provider = provider,
                            onEdit = onEdit
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingProviderConfigPage(
    provider: ProviderSetting,
    onEdit: (ProviderSetting) -> Unit,
    onDelete: () -> Unit
) {
    var internalProvider by remember(provider) { mutableStateOf(provider) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showTestDialog by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .floatingToolbarVerticalNestedScroll(
                    expanded = expanded,
                    onExpand = { expanded = true },
                    onCollapse = { expanded = false },
                )
                .verticalScroll(rememberScrollState())
                // 底部留出悬浮工具栏的位置
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 128.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ProviderConfigure(
                provider = internalProvider,
                onEdit = {
                    internalProvider = it
                }
            )

            // 账号类的额度查询写死在 Provider 里，没有这一项
            (internalProvider as? ProviderSetting.ApiKey)?.let { apiKeyProvider ->
                // 多密钥时额度只查其中一把（见 ai 层 auxiliaryKey 的选取规则），标注来源避免误解
                val quotaSourceLabel = quotaSourceKeyLabel(provider)
                SettingProviderQuotaQuery(
                    provider = apiKeyProvider,
                    // 额度按已保存的配置查，没开就不留这一行
                    supportingContent = if (provider.supportsQuota) {
                        {
                            Column {
                                ProviderQuotaText(providerSetting = provider)
                                quotaSourceLabel?.let { label ->
                                    Text(
                                        text = stringResource(R.string.provider_models_quota_source, label),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else null,
                    onEdit = { internalProvider = apiKeyProvider.withQuotaQuery(it) }
                )
            }

            // 硅基流动图标
            if (provider is ProviderSetting.OpenAI && provider.baseUrl.contains("siliconflow.cn")) {
                SiliconFlowPowerByIcon(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 16.dp)
                )
            }
        }

        // 键盘弹出时收起，不然会盖住正在输入的那一行
        AnimatedVisibility(
            visible = !WindowInsets.isImeVisible,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -ScreenOffset),
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
        ) {
            HorizontalFloatingToolbar(
                expanded = expanded,
                colors = CustomColors.floatingToolbarColors,
                leadingContent = {
                    IconButton(onClick = { showTestDialog = true }) {
                        Icon(HugeIcons.Connect, null)
                    }

                    if (!internalProvider.builtIn) {
                        IconButton(
                            onClick = {
                                showDeleteDialog = true
                            },
                        ) {
                            Icon(HugeIcons.Delete01, stringResource(R.string.delete))
                        }
                    }
                },
            ) {
                Button(
                    onClick = {
                        val providerToSave: ProviderSetting = internalProvider
                        onEdit(providerToSave.copyProvider(name = providerToSave.name.trim()))
                    }
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            HugeIcons.FloppyDisk,
                            contentDescription = stringResource(R.string.setting_provider_page_save)
                        )
                        AnimatedVisibility(expanded) {
                            Row {
                                Spacer(modifier = Modifier.size(8.dp))
                                Text(stringResource(R.string.setting_provider_page_save))
                            }
                        }
                    }
                }
            }
        }
    }

    // 工具栏在键盘弹出时会被移出 composition，dialog 不能挂在它下面
    if (showTestDialog) {
        ProviderConnectionTestDialog(
            internalProvider = internalProvider,
            onDismissRequest = { showTestDialog = false },
        )
    }

    // Delete confirmation dialog
    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(stringResource(R.string.confirm_delete))
            },
            text = {
                Text(stringResource(R.string.setting_provider_page_delete_dialog_text))
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDelete()
                    }
                ) {
                    Text(stringResource(R.string.delete))
                }
            }
        )
    }
}

@Composable
private fun SettingProviderModelPage(
    provider: ProviderSetting,
    onEdit: (ProviderSetting) -> Unit
) {
    ModelList(
        providerSetting = provider,
        onUpdateProvider = onEdit
    )
}

@Composable
private fun SettingProviderAdvancedPage(
    provider: ProviderSetting,
    onEdit: (ProviderSetting) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CustomHeaders(
            headers = provider.customHeaders,
            onUpdate = { headers ->
                onEdit(provider.copyProvider(customHeaders = headers))
            }
        )
    }
}

@Composable
private fun ModelList(
    providerSetting: ProviderSetting,
    onUpdateProvider: (ProviderSetting) -> Unit
) {
    val providerManager = koinInject<ProviderManager>()
    // 增删、排序已添加的模型不影响远端列表，去掉 models 再作为 key，避免每次编辑都重新请求
    val listKey = remember(providerSetting) { providerSetting.copyProvider(models = emptyList()) }
    var refreshCount by remember { mutableIntStateOf(0) }
    val remoteModels by produceState(RemoteModels(), listKey, refreshCount) {
        value = value.copy(loading = true, error = null)
        value = try {
            val provider = providerManager.getProviderByType(listKey)
            // 多密钥 OpenAI 逐 Key 发现：每把 Key 一组，失败只影响自己那一组
            val groups = if (listKey is ProviderSetting.OpenAI && listKey.keyEntries.isNotEmpty()) {
                (provider as? OpenAIProvider)?.listModelsByKey(listKey)
                    ?.map { group -> group.copy(models = group.models.sortedBy { it.modelId }) }
                    ?: emptyList()
            } else {
                listOf(
                    ProviderKeyModelGroup(
                        keyId = listKey.id,
                        label = "",
                        models = provider.listModels(listKey).sortedBy { it.modelId },
                    )
                )
            }
            RemoteModels(groups = groups, models = groups.mergeModels())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.printStackTrace()
            // 失败时保留上次拿到的列表
            value.copy(loading = false, error = e)
        }
    }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val lazyListState = rememberLazyListState()
    val reorderableLazyListState = rememberReorderableLazyListState(lazyListState) { from, to ->
        resolveProviderModelReorder(providerSetting.models, from.key, to.key)?.let { reorder ->
            onUpdateProvider(providerSetting.moveMove(reorder.fromIndex, reorder.toIndex))
        }
    }
    val sections = remember(providerSetting.models) {
        groupProviderModelsByType(providerSetting.models)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (providerSetting.models.isEmpty()) {
            ExtensionEmptyState(
                message = stringResource(R.string.setting_provider_page_no_models),
                description = stringResource(R.string.setting_provider_page_add_models_hint),
                icon = HugeIcons.Package01,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .floatingToolbarVerticalNestedScroll(
                        expanded = expanded,
                        onExpand = { expanded = true },
                        onCollapse = { expanded = false },
                    ),
                contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 128.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                state = lazyListState
            ) {
                sections.forEach { section ->
                    item(key = "group:${section.type.name}") {
                        ProviderModelTypeHeader(
                            type = section.type,
                            count = section.models.size,
                        )
                    }
                    items(
                        items = section.models,
                        key = { item -> providerModelReorderKey(item) },
                    ) { item ->
                        ReorderableItem(
                            state = reorderableLazyListState,
                            key = providerModelReorderKey(item)
                        ) { isDragging ->
                            ModelCard(
                                model = item,
                                onDelete = {
                                    onUpdateProvider(providerSetting.delModel(item))
                                },
                                onEdit = { editedModel ->
                                    onUpdateProvider(providerSetting.editModel(editedModel))
                                },
                                parentProvider = providerSetting,
                                modifier = longPressReorder(isDragging),
                            )
                        }
                    }
                }
            }
        }
        HorizontalFloatingToolbar(
            expanded = expanded,
            colors = CustomColors.floatingToolbarColors,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -ScreenOffset),
        ) {
            AddModelButton(
                remoteModels = remoteModels,
                onRefresh = { refreshCount++ },
                selectedModels = providerSetting.models,
                onAddModel = {
                    onUpdateProvider(providerSetting.addModel(it))
                },
                onRemoveModel = {
                    onUpdateProvider(providerSetting.delModel(it))
                },
                expanded = expanded,
                parentProvider = providerSetting,
                onUpdateProvider = onUpdateProvider
            )
        }
    }
}

@Composable
private fun ProviderModelTypeHeader(
    type: ModelType,
    count: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(modelTypeLabelRes(type)),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = stringResource(R.string.provider_models_group_count, count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModelSettingsForm(
    model: Model,
    onModelChange: (Model) -> Unit,
    isEdit: Boolean,
    parentProvider: ProviderSetting? = null
) {
    val tabs = modelFormTabsFor(model.type)
    // 页签数量随模型类型变化（重排模型没有内置工具页签）；rememberPagerState 只捕获第一次的 lambda，
    // 因此用 rememberUpdatedState 间接读取最新数量，并在类型切换后把越界的当前页拉回最后一页。
    val latestTabs = rememberUpdatedState(tabs)
    val pagerState = rememberPagerState { latestTabs.value.size }
    LaunchedEffect(tabs.size) {
        if (pagerState.currentPage > tabs.lastIndex) {
            pagerState.scrollToPage(tabs.lastIndex)
        }
    }

    fun setModelId(id: String) {
        val updated = if (model.type == ModelType.CHAT) {
            model.copy(modelId = id, displayName = id).withNewChatModelDefaults()
        } else {
            model.copy(
                modelId = id,
                displayName = id,
                inputModalities = ModelRegistry.MODEL_INPUT_MODALITIES.getData(id),
                outputModalities = ModelRegistry.MODEL_OUTPUT_MODALITIES.getData(id),
                abilities = ModelRegistry.MODEL_ABILITIES.getData(id),
            )
        }
        onModelChange(updated)
    }

    Column {
        PagerTabs(
            pagerState = pagerState,
            tabs = tabs,
        )

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth()
        ) { page ->
            when (tabs[page]) {
                ModelFormTab.BASIC -> {
                    // 基本设置页面
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(vertical = 16.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        OutlinedTextField(
                            value = model.modelId,
                            onValueChange = {
                                if (!isEdit) {
                                    setModelId(it.trim())
                                }
                            },
                            label = { Text(stringResource(R.string.setting_provider_page_model_id)) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                if (!isEdit) {
                                    Text(stringResource(R.string.setting_provider_page_model_id_placeholder))
                                }
                            },
                            enabled = !isEdit
                        )

                        OutlinedTextField(
                            value = model.displayName,
                            onValueChange = {
                                onModelChange(model.copy(displayName = it))
                            },
                            label = { Text(stringResource(if (isEdit) R.string.setting_provider_page_model_name else R.string.setting_provider_page_model_display_name)) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = {
                                if (!isEdit) {
                                    Text(stringResource(R.string.setting_provider_page_model_display_name_placeholder))
                                }
                            }
                        )

                        ModelTypeSelector(
                            selectedType = model.type,
                            onTypeSelected = {
                                onModelChange(model.withSelectedModelType(it, isEdit))
                            }
                        )

                        ModelModalitySelector(
                            model = model,
                            provider = parentProvider,
                            inputModalities = model.inputModalities,
                            onUpdateInputModalities = {
                                onModelChange(model.copy(inputModalities = it))
                            },
                            outputModalities = model.outputModalities,
                            onUpdateOutputModalities = {
                                onModelChange(model.copy(outputModalities = it))
                            }
                        )

                        if (model.showsModelPricingSettings()) {
                            ModelPricingEditor(
                                modelId = model.id,
                                priceConfig = model.priceConfig,
                                onPriceConfigChange = { config ->
                                    onModelChange(model.copy(priceConfig = config))
                                },
                            )
                        }

                        if (model.showsChatModelSettings()) {
                            ModalAbilitySelector(
                                abilities = model.abilities,
                                onUpdateAbilities = {
                                    onModelChange(model.copy(abilities = it))
                                }
                            )

                            ModelContextLengthSelector(
                                contextLength = model.contextLength,
                                onUpdateContextLength = {
                                    onModelChange(model.copy(contextLength = it))
                                }
                            )

                            ModelCompactionThresholdSelector(
                                threshold = model.compactionThresholdTokens,
                                onUpdateThreshold = {
                                    onModelChange(model.copy(compactionThresholdTokens = it))
                                },
                            )
                        }

                    }
                }

                ModelFormTab.ADVANCED -> {
                    // 高级设置页面
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // 覆盖配置是提供商的独立副本，账号凭据不能复制出去，账号型提供商不支持覆盖
                        if (parentProvider !is ProviderSetting.Account) {
                            ProviderOverrideSettings(
                                providerOverride = model.providerOverwrite,
                                onUpdateProviderOverride = { providerOverride ->
                                    onModelChange(model.copy(providerOverwrite = providerOverride))
                                },
                                parentProvider = parentProvider
                            )
                        }

                        CustomHeaders(
                            headers = model.customHeaders,
                            onUpdate = { headers ->
                                onModelChange(model.copy(customHeaders = headers))
                            }
                        )

                        CustomBodies(
                            customBodies = model.customBodies,
                            onUpdate = { bodies ->
                                onModelChange(model.copy(customBodies = bodies))
                            }
                        )
                    }
                }

                ModelFormTab.BUILT_IN_TOOLS -> {
                    // 内置工具页面
                    BuiltInToolsSettings(
                        tools = model.tools,
                        onUpdateTools = { tools ->
                            onModelChange(model.copy(tools = tools))
                        }
                    )
                }
            }
        }
    }
}

/**
 * 提供商远端的可用模型列表。
 *
 * [groups] 保留逐密钥的来源信息（多密钥 OpenAI 时每把 Key 一组；单密钥/非 OpenAI 时只有一个合成分组），
 * [models] 仍是所有成功分组的并集去重结果，供「已添加判断/徽标/全选」沿用旧语义。
 * [error] 不为空时 [models]/[groups] 是上次成功拿到的结果。
 */
private data class RemoteModels(
    val groups: List<ProviderKeyModelGroup> = emptyList(),
    val models: List<Model> = emptyList(),
    val loading: Boolean = false,
    val error: Throwable? = null,
)

/**
 * 模型选择弹层里的一个分组小节。
 *
 * [models] 已经过「关键词过滤 + 跨组按 modelId 去重」，即这个分组实际要渲染的行；
 * [totalModelCount] 是该密钥过滤前的模型数，用于标题上显示「N 个模型」而不随搜索变化。
 * [keyCounts] 记录每个 modelId 被多少把密钥看到，>1 时行尾显示「N 把密钥」。
 * [error] 非空表示这把密钥拉取失败，此时 [models] 为空但小节仍保留，以便把失败原因显示出来。
 */
internal data class ProviderModelGroupSection(
    val keyId: Uuid,
    val label: String,
    val models: List<Model>,
    val totalModelCount: Int,
    val keyCounts: Map<String, Int>,
    val error: String? = null,
)

/**
 * 把逐密钥结果整理成可渲染的小节。
 *
 * 规则：
 * - 失败的分组永远保留（哪怕没有模型），否则用户看不到「为什么这把 Key 没有模型」；
 * - 搜索关键词在组内生效，组内过滤后为空且不是失败组时整组不显示；
 * - 同一 modelId 只在首次出现的分组里显示一次（多把 Key 都能看到时不重复刷屏），
 *   并在 [ProviderModelGroupSection.keyCounts] 里记下它被几把密钥看到；
 * - 分组顺序与入参一致（即 keyEntries 顺序）。
 */
internal fun buildModelGroupSections(
    groups: List<ProviderKeyModelGroup>,
    filterText: String,
): List<ProviderModelGroupSection> {
    // 被多少把密钥看到：只看成功分组，且同一把 Key 内重复的 modelId 只算一次
    val keyCounts = HashMap<String, Int>()
    groups.forEach { group ->
        if (group.error != null) return@forEach
        group.models.distinctByModelId().forEach { model ->
            keyCounts[model.modelId] = (keyCounts[model.modelId] ?: 0) + 1
        }
    }

    val seenModelIds = HashSet<String>()
    val sections = ArrayList<ProviderModelGroupSection>(groups.size)
    groups.forEach { group ->
        val visible = group.models
            .filterByKeywords(filterText)
            // 跨组去重：同一 modelId 只在首次出现的小节里渲染
            .filter { seenModelIds.add(it.modelId) }
        if (visible.isEmpty() && group.error == null) return@forEach
        sections += ProviderModelGroupSection(
            keyId = group.keyId,
            label = group.label,
            models = visible,
            totalModelCount = group.models.size,
            keyCounts = visible.associate { it.modelId to (keyCounts[it.modelId] ?: 1) },
            error = group.error,
        )
    }
    return sections
}

/** 分组小节里过滤后可见的全部模型，「全选/取消全选」只作用于此。 */
internal fun List<ProviderModelGroupSection>.visibleModels(): List<Model> =
    flatMap { it.models }

/**
 * 额度查询实际会用到的那把密钥的展示名，用于在额度旁标注来源。
 *
 * 与 ai 层 `OpenAIProvider.auxiliaryKey()` 的选取规则一致：优先第一把启用且协议为
 * OpenAI Chat Completions 的密钥，否则退到第一把启用密钥。没有多密钥时返回 null
 * （单密钥/旧 apiKey 路径无需标注）。
 */
internal fun quotaSourceKeyLabel(providerSetting: ProviderSetting): String? {
    val openAi = providerSetting as? ProviderSetting.OpenAI ?: return null
    if (openAi.keyEntries.isEmpty()) return null
    val active = openAi.keyEntries.withIndex().filter { it.value.enabled && it.value.key.isNotBlank() }
    // 只有一把可用密钥时标注没有信息量，保持原来的单行额度显示
    if (active.size < 2) return null
    val preferred = active.firstOrNull { it.value.protocol == ProviderProtocol.OPENAI_CHAT } ?: active.first()
    return providerKeyLabel(index = preferred.index, key = preferred.value.key)
}

@Composable
private fun AddModelButton(
    remoteModels: RemoteModels,
    onRefresh: () -> Unit,
    selectedModels: List<Model>,
    expanded: Boolean,
    onAddModel: (Model) -> Unit,
    onRemoveModel: (Model) -> Unit,
    parentProvider: ProviderSetting,
    onUpdateProvider: (ProviderSetting) -> Unit
) {
    val dialogState = useEditState<Model> {
        onAddModel(it.copy(displayName = it.displayName.trim()))
    }
    val scope = rememberCoroutineScope()

    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModelPicker(
            remoteModels = remoteModels,
            onRefresh = onRefresh,
            selectedModels = selectedModels,
            onModelSelected = { model ->
                onAddModel(model.withNewChatModelDefaults())
            },
            onModelDeselected = { model ->
                onRemoveModel(model)
            },
            onAllModelSelected = {
                onUpdateProvider(
                    parentProvider.copyProvider(
                        models = parentProvider.models + it.filter { model ->
                            parentProvider.models.none { existing -> existing.modelId == model.modelId }
                        }.map { model ->
                            model.withNewChatModelDefaults()
                        }
                    )
                )
            },
            onAllModelDeselected = { filteredModels ->
                onUpdateProvider(
                    parentProvider.copyProvider(
                        models = parentProvider.models.filter { model ->
                            filteredModels.none { filtered -> filtered.modelId == model.modelId }
                        }
                    )
                )
            }
        )

        Button(
            onClick = {
                dialogState.open(Model().withNewChatModelDefaults())
            }
        ) {
            Row(
                modifier = Modifier,
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    HugeIcons.Add01,
                    contentDescription = stringResource(R.string.setting_provider_page_add_model)
                )
                AnimatedVisibility(expanded) {
                    Row {
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(stringResource(R.string.setting_provider_page_add_new_model))
                    }
                }
            }
        }
    }

    if (dialogState.isEditing) {
        dialogState.currentState?.let { modelState ->
            val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
            ModalBottomSheet(
                onDismissRequest = {
                    dialogState.dismiss()
                },
                sheetState = sheetState,
                sheetGesturesEnabled = false,
                dragHandle = {
                    IconButton(
                        onClick = {
                            scope.launch {
                                sheetState.hide()
                                dialogState.dismiss()
                            }
                        }
                    ) {
                        Icon(HugeIcons.ArrowDown01, null)
                    }
                }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.95f)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.setting_provider_page_add_model),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        ModelSettingsForm(
                            model = modelState,
                            onModelChange = { dialogState.currentState = it },
                            isEdit = false,
                            parentProvider = parentProvider
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(
                            onClick = {
                                dialogState.dismiss()
                            },
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(
                            onClick = {
                                if (modelState.modelId.isNotBlank() && modelState.displayName.isNotBlank()) {
                                    dialogState.confirm()
                                }
                            },
                        ) {
                            Text(stringResource(R.string.setting_provider_page_add))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPicker(
    remoteModels: RemoteModels,
    onRefresh: () -> Unit,
    selectedModels: List<Model>,
    onModelSelected: (Model) -> Unit,
    onModelDeselected: (Model) -> Unit,
    onAllModelSelected: (List<Model>) -> Unit,
    onAllModelDeselected: (List<Model>) -> Unit
) {
    var showModal by remember { mutableStateOf(false) }
    if (showModal) {
        ModalBottomSheet(
            onDismissRequest = { showModal = false },
            sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
        ) {
            var filterText by remember { mutableStateOf("") }
            // 分组 + 组内过滤 + 跨组去重；失败组保留，空组隐藏
            val sections = buildModelGroupSections(remoteModels.groups, filterText)
            // 「全选/取消全选」只作用于过滤后可见的模型
            val filteredModels = sections.visibleModels()
            // 只有一个分组时（单密钥 / 非 OpenAI）不显示分组标题，保持原样
            val showGroupHeaders = remoteModels.groups.size > 1
            val collapsedGroups = remember { mutableStateMapOf<Uuid, Boolean>() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.9f)
                    .padding(8.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // 标题栏和添加所有按钮
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.setting_provider_page_avaliable_models),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )

                    IconButton(
                        onClick = onRefresh,
                        enabled = !remoteModels.loading,
                    ) {
                        Icon(HugeIcons.Refresh01, contentDescription = "Refresh")
                    }

                    val unselectedCount = filteredModels.count { model ->
                        selectedModels.none { it.modelId == model.modelId }
                    }

                    TextButton(
                        onClick = {
                            if (unselectedCount > 0) {
                                onAllModelSelected(filteredModels)
                            } else {
                                onAllModelDeselected(filteredModels)
                            }
                        },
                    ) {
                        Text(
                            if (unselectedCount > 0) stringResource(
                                R.string.setting_provider_page_select_all,
                                unselectedCount
                            ) else stringResource(R.string.setting_provider_page_deselect_models)
                        )
                    }
                }

                if (remoteModels.loading) {
                    LinearWavyProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                    )
                }

                remoteModels.error?.let { error ->
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    ) {
                        Text(
                            text = error.message ?: error.javaClass.simpleName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    sections.forEach { section ->
                        if (showGroupHeaders) {
                            val collapsed = collapsedGroups[section.keyId] == true
                            item(key = "header-${section.keyId}") {
                                ModelGroupHeader(
                                    section = section,
                                    collapsed = collapsed,
                                    onToggle = {
                                        collapsedGroups[section.keyId] = !collapsed
                                    },
                                )
                            }
                            if (collapsed) return@forEach
                        }
                        itemsIndexed(
                            items = section.models,
                            key = { _, model -> "${section.keyId}-${model.modelId}" },
                        ) { index, model ->
                            RemoteModelRow(
                                model = model,
                                shape = cardGroupItemShape(index, section.models.size),
                                added = selectedModels.any { it.modelId == model.modelId },
                                keyCount = section.keyCounts[model.modelId] ?: 1,
                                onCheckedChange = { checked ->
                                    if (checked) {
                                        onModelSelected(model)
                                    } else {
                                        // 从selectedModels中计算出要删除的model，因为删除需要id匹配，而不是ModelId
                                        onModelDeselected(
                                            selectedModels.firstOrNull { it.modelId == model.modelId } ?: model
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = filterText,
                    onValueChange = {
                        filterText = it
                    },
                    label = { Text(stringResource(R.string.setting_provider_page_filter_placeholder)) },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(stringResource(R.string.setting_provider_page_filter_example))
                    },
                )
            }
        }
    }
    BadgedBox(
        badge = {
            if (remoteModels.models.isNotEmpty()) {
                Badge {
                    Text(remoteModels.models.size.toString())
                }
            }
        }
    ) {
        IconButton(
            onClick = {
                showModal = true
            }
        ) {
            Icon(HugeIcons.Package01, null)
        }
    }
}

/**
 * 一把密钥的小节标题：可点按折叠，显示 label + 该密钥的模型数，失败时追加一行红色说明。
 * 只在有多个密钥分组时出现，单密钥/非 OpenAI 保持原来的扁平列表。
 */
@Composable
private fun ModelGroupHeader(
    section: ProviderModelGroupSection,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = HugeIcons.ArrowDown01,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(if (collapsed) -90f else 0f),
            )
            Text(
                text = section.label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = stringResource(R.string.provider_models_group_count, section.totalModelCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        section.error?.let { message ->
            Text(
                text = stringResource(R.string.provider_models_group_failed, message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 远端模型行，沿用原来的卡片样式；多把密钥都能看到该模型时行尾显示「N 把密钥」。 */
@Composable
private fun RemoteModelRow(
    model: Model,
    shape: Shape,
    added: Boolean,
    keyCount: Int,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        ) {
            AutoAIIcon(model.modelId, Modifier.size(32.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = model.modelId,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    if (keyCount > 1) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.provider_models_key_count, keyCount),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    ModelTypeTag(model = model)
                    if (model.showsChatMetadataTags()) {
                        val modelMeta = remember(model) {
                            model.copy(
                                inputModalities = ModelRegistry.MODEL_INPUT_MODALITIES.getData(model.modelId),
                                outputModalities = ModelRegistry.MODEL_OUTPUT_MODALITIES.getData(model.modelId),
                                abilities = ModelRegistry.MODEL_ABILITIES.getData(model.modelId),
                            )
                        }
                        ModelModalityTag(model = modelMeta)
                        ModelAbilityTag(model = modelMeta)
                    }
                }
            }
            FilledTonalIconToggleButton(
                checked = added,
                onCheckedChange = onCheckedChange,
            ) {
                Icon(if (added) HugeIcons.Tick01 else HugeIcons.Add01, null)
            }
        }
    }
}

@Composable
private fun ModelTypeSelector(
    selectedType: ModelType,
    onTypeSelected: (ModelType) -> Unit
) {
    Text(
        stringResource(R.string.setting_provider_page_model_type),
        style = MaterialTheme.typography.titleSmall
    )
    ConnectedChoiceButtons(
        options = ModelType.entries,
        selected = selectedType,
        onSelect = onTypeSelected,
    ) { type, selected ->
        ConnectedChoiceLabel(
            text = stringResource(modelTypeLabelRes(type)),
            selected = selected,
        )
    }
}

@Composable
private fun ModelModalitySelector(
    model: Model,
    provider: ProviderSetting?,
    inputModalities: List<Modality>,
    onUpdateInputModalities: (List<Modality>) -> Unit,
    outputModalities: List<Modality>,
    onUpdateOutputModalities: (List<Modality>) -> Unit
) {
    if (model.type == ModelType.CHAT) {
        Text(
            stringResource(R.string.setting_provider_page_input_modality),
            style = MaterialTheme.typography.titleSmall
        )
        ModalityChoiceChips(
            options = selectableModelInputModalities(provider),
            selected = inputModalities,
            onToggle = { modality, checked ->
                onUpdateInputModalities(toggleModelInputModality(inputModalities, modality, checked))
            },
        )

        Text(
            stringResource(R.string.setting_provider_page_output_modality),
            style = MaterialTheme.typography.titleSmall
        )
        ModalityChoiceChips(
            options = selectableModelOutputModalities,
            selected = outputModalities,
            onToggle = { modality, checked ->
                onUpdateOutputModalities(toggleModelOutputModality(outputModalities, modality, checked))
            },
        )
    }
}

/**
 * 3 个输入模态若使用等宽 Connected 按钮，选中时展开的勾选图标会挤压文案；
 * 这里复用设置页已有的 FlowRow + FilterChip：宽度随文案自适应，窄屏或长译文自动换行。
 */
@Composable
private fun ModalityChoiceChips(
    options: List<Modality>,
    selected: List<Modality>,
    onToggle: (Modality, Boolean) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { modality ->
            val isSelected = modality in selected
            FilterChip(
                selected = isSelected,
                onClick = { onToggle(modality, !isSelected) },
                label = {
                    Text(
                        text = modalityLabel(modality),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = HugeIcons.Tick01,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
        }
    }
}

@Composable
private fun modalityLabel(modality: Modality): String = stringResource(
    when (modality) {
        Modality.TEXT -> R.string.setting_provider_page_text
        Modality.IMAGE -> R.string.setting_provider_page_image
        Modality.AUDIO -> R.string.setting_provider_page_audio
    }
)

@Composable
fun ModalAbilitySelector(
    abilities: List<ModelAbility>,
    onUpdateAbilities: (List<ModelAbility>) -> Unit
) {
    Text(
        stringResource(R.string.setting_provider_page_abilities),
        style = MaterialTheme.typography.titleSmall
    )
    ConnectedMultiChoiceButtons(
        options = ModelAbility.entries,
        selected = abilities,
        onToggle = { ability, checked ->
            onUpdateAbilities(if (checked) abilities + ability else abilities - ability)
        },
    ) { ability, selected ->
        ConnectedChoiceLabel(
            text = stringResource(
                when (ability) {
                    ModelAbility.TOOL -> R.string.setting_provider_page_tool
                    ModelAbility.REASONING -> R.string.setting_provider_page_reasoning
                }
            ),
            selected = selected,
            icon = HugeIcons.Tick01,
        )
    }
}

// 常见的上下文窗口大小，其余的走自定义输入
private val ContextLengthPresets = listOf(128_000, 200_000, 1_000_000)
private val CompactionThresholdPresets = listOf(128_000, 200_000, 272_000, 1_000_000)

@Composable
private fun ModelContextLengthSelector(
    contextLength: Int,
    onUpdateContextLength: (Int) -> Unit
) {
    var custom by remember { mutableStateOf(contextLength !in ContextLengthPresets) }
    // 输入过程中允许为空，只有合法的正整数才写回模型
    var customText by remember { mutableStateOf(contextLength.toString()) }

    Text(
        stringResource(R.string.setting_provider_page_context_length),
        style = MaterialTheme.typography.titleSmall
    )
    // null 表示自定义
    ConnectedChoiceButtons(
        options = ContextLengthPresets + null,
        selected = if (custom) null else contextLength,
        onSelect = { preset ->
            custom = preset == null
            if (preset != null) {
                customText = preset.toString()
                onUpdateContextLength(preset)
            }
        },
    ) { preset, selected ->
        ConnectedChoiceLabel(
            text = preset?.formatNumber() ?: stringResource(R.string.setting_provider_page_context_length_custom),
            selected = selected,
        )
    }
    AnimatedVisibility(visible = custom) {
        OutlinedTextField(
            value = customText,
            onValueChange = { value ->
                customText = value.filter { it.isDigit() }
                customText.toIntOrNull()?.takeIf { it > 0 }?.let(onUpdateContextLength)
            },
            modifier = Modifier.fillMaxWidth(),
            suffix = { Text("tokens") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = (customText.toIntOrNull() ?: 0) <= 0,
        )
    }
}

@Composable
private fun ModelCompactionThresholdSelector(
    threshold: Int?,
    onUpdateThreshold: (Int?) -> Unit,
) {
    var editingCustom by rememberSaveable(threshold) {
        mutableStateOf(threshold != null && threshold !in CompactionThresholdPresets)
    }
    var customText by rememberSaveable(threshold) { mutableStateOf(threshold?.toString().orEmpty()) }
    Text(
        stringResource(R.string.setting_provider_page_compaction_threshold),
        style = MaterialTheme.typography.titleSmall,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FilterChip(
            selected = threshold == null && !editingCustom,
            onClick = {
                editingCustom = false
                customText = ""
                onUpdateThreshold(null)
            },
            label = { Text(stringResource(R.string.setting_provider_page_follow_global)) },
        )
        CompactionThresholdPresets.forEach { preset ->
            FilterChip(
                selected = threshold == preset && !editingCustom,
                onClick = {
                    editingCustom = false
                    customText = preset.toString()
                    onUpdateThreshold(preset)
                },
                label = { Text(preset.formatNumber()) },
            )
        }
        FilterChip(
            selected = editingCustom,
            onClick = { editingCustom = true },
            label = { Text(stringResource(R.string.setting_provider_page_custom)) },
        )
    }

    AnimatedVisibility(visible = editingCustom) {
        OutlinedTextField(
            value = customText,
            onValueChange = { value ->
                customText = value.filter(Char::isDigit)
                parsePositiveCompactionThreshold(customText)?.let(onUpdateThreshold)
            },
            modifier = Modifier.fillMaxWidth(),
            suffix = { Text(stringResource(R.string.setting_provider_page_tokens)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = (customText.toIntOrNull() ?: 0) <= 0,
        )
    }
}

@Composable
private fun ModelCard(
    model: Model,
    modifier: Modifier = Modifier,
    onDelete: () -> Unit,
    onEdit: (Model) -> Unit,
    parentProvider: ProviderSetting
) {
    val dialogState = useEditState<Model> {
        onEdit(it.copy(displayName = it.displayName.trim()))
    }
    val scope = rememberCoroutineScope()
    var showDeleteDialog by remember { mutableStateOf(false) }


    if (dialogState.isEditing) {
        dialogState.currentState?.let { editingModel ->
            val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
            ModalBottomSheet(
                onDismissRequest = {
                    dialogState.dismiss()
                },
                sheetState = sheetState,
                sheetGesturesEnabled = false,
                dragHandle = null,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.95f)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    sheetState.hide()
                                    dialogState.dismiss()
                                }
                            },
                            modifier = Modifier.align(Alignment.CenterStart)
                        ) {
                            Icon(HugeIcons.Cancel01, null)
                        }
                        Text(
                            text = stringResource(R.string.setting_provider_page_edit_model),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        ModelSettingsForm(
                            model = editingModel,
                            onModelChange = { dialogState.currentState = it },
                            isEdit = true,
                            parentProvider = parentProvider
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(
                            onClick = {
                                dialogState.dismiss()
                            },
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(
                            onClick = {
                                if (editingModel.displayName.isNotBlank()) {
                                    dialogState.confirm()
                                }
                            },
                        ) {
                            Text(stringResource(R.string.confirm))
                        }
                    }
                }
            }
        }
    }

    Card(
        onClick = { dialogState.open(model.copy()) },
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
            ) {
                AutoAIIcon(
                    name = model.modelId,
                    modifier = Modifier.size(36.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (model.providerOverwrite != null) {
                        Tag(type = TagType.INFO) {
                            Text(
                                model.providerOverwrite?.javaClass?.simpleName ?: model.providerOverwrite?.name
                                ?: "ProviderOverwrite"
                            )
                        }
                    }
                    ModelTypeTag(model = model)
                    if (model.showsChatMetadataTags()) {
                        ModelModalityTag(model = model)
                        ModelAbilityTag(model = model)
                    }
                }
            }

            ItemActionMenu(
                actions = listOf(
                    ItemAction(
                        text = stringResource(R.string.delete),
                        icon = HugeIcons.Delete01,
                        destructive = true,
                        onClick = { showDeleteDialog = true },
                    ),
                )
            )
        }
    }

    RikkaConfirmDialog(
        show = showDeleteDialog,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showDeleteDialog = false
            onDelete()
        },
        onDismiss = { showDeleteDialog = false },
    ) {
        Text(stringResource(R.string.common_delete_confirm_message, model.displayName))
    }
}

@Composable
private fun BuiltInToolsSettings(
    tools: Set<BuiltInTools>,
    onUpdateTools: (Set<BuiltInTools>) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.setting_page_built_in_tools),
            style = MaterialTheme.typography.titleMedium
        )

        Text(
            text = stringResource(R.string.setting_page_built_in_tools_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val availableTools = listOf(
            BuiltInTools.Search to Pair(
                stringResource(R.string.setting_page_built_in_tools_search),
                stringResource(R.string.setting_page_built_in_tools_search_desc)
            ),
            BuiltInTools.UrlContext to Pair(
                stringResource(R.string.setting_page_built_in_tools_url_context),
                stringResource(R.string.setting_page_built_in_tools_url_context_desc)
            ),
            BuiltInTools.ImageGeneration to Pair(
                stringResource(R.string.setting_page_built_in_tools_image_generation),
                stringResource(R.string.setting_page_built_in_tools_image_generation_desc)
            )
        )

        // 弹窗底色和 CardGroup 默认的底色太接近，换一个深一档的
        val itemColors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        CardGroup {
            availableTools.fastForEach { (tool, info) ->
                val (title, description) = info
                val checked = tool in tools
                val toggle = { enabled: Boolean ->
                    onUpdateTools(if (enabled) tools + tool else tools - tool)
                }
                item(
                    onClick = { toggle(!checked) },
                    colors = itemColors,
                    supportingContent = { Text(description) },
                    trailingContent = { Switch(checked = checked, onCheckedChange = toggle) },
                    headlineContent = { Text(title) },
                )
            }
        }
    }
}

@Composable
private fun ProviderOverrideSettings(
    providerOverride: ProviderSetting?,
    onUpdateProviderOverride: (ProviderSetting?) -> Unit,
    parentProvider: ProviderSetting?
) {
    var showProviderConfig by remember { mutableStateOf(false) }
    var editingProvider by remember { mutableStateOf<ProviderSetting?>(null) }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.setting_provider_page_provider_override),
            style = MaterialTheme.typography.titleSmall
        )

        Text(
            text = stringResource(R.string.setting_provider_page_provider_override_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (providerOverride != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AutoAIIcon(
                            providerOverride.name,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = "${providerOverride.name} (Override)",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                editingProvider = providerOverride
                                showProviderConfig = true
                            }
                        ) {
                            Icon(HugeIcons.Tools, contentDescription = "Edit override")
                        }
                        IconButton(
                            onClick = {
                                onUpdateProviderOverride(null)
                            }
                        ) {
                            Icon(HugeIcons.Cancel01, contentDescription = "Remove override")
                        }
                    }
                }
            }
        } else {
            Button(
                onClick = {
                    editingProvider = parentProvider?.copyProvider(
                        id = Uuid.random(),
                        builtIn = false,
                        models = emptyList(), // 这里必须设置为空，不然会导致循环依赖JSON
                        description = {},
                    )
                    showProviderConfig = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(HugeIcons.Add01, contentDescription = null)
                Spacer(modifier = Modifier.size(8.dp))
                Text(stringResource(R.string.setting_provider_page_add_provider_override))
            }
        }

        // Provider configuration modal
        if (showProviderConfig && editingProvider != null) {
            ModalBottomSheet(
                onDismissRequest = {
                    showProviderConfig = false
                    editingProvider = null
                },
                sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
                // 和服务商详情页同一个底色，里面的分段表单才分得开
                containerColor = MaterialTheme.colorScheme.surface,
            ) {
                var internalProvider by remember(editingProvider) { mutableStateOf(editingProvider!!) }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.9f)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.setting_provider_page_configure_provider_override),
                        style = MaterialTheme.typography.titleLarge,
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        ProviderConfigure(
                            provider = internalProvider,
                            allowTypeSwitch = true,
                            onEdit = { internalProvider = it }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(
                            onClick = {
                                showProviderConfig = false
                                editingProvider = null
                            },
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                        Button(
                            onClick = {
                                onUpdateProviderOverride(internalProvider.copyProvider(name = internalProvider.name.trim()))
                                showProviderConfig = false
                                editingProvider = null
                            },
                        ) {
                            Text(stringResource(R.string.setting_provider_page_save))
                        }
                    }
                }
            }
        }
    }
}
