package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.localmodels.LocalModelSource

/**
 * 搜索框。[searching] 为 true 时只在输入框尾部显示小进度圈，
 * 不把整页切成 Loading（顾问要求：搜索中不闪整页）。
 */
@Composable
internal fun HubSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholderRes: Int,
    searching: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier,
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        placeholder = {
            Text(
                text = stringResource(placeholderRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingIcon = {
            Icon(HugeIcons.Search01, contentDescription = null)
        },
        trailingIcon = {
            when {
                searching -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                query.isNotEmpty() -> IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = HugeIcons.Cancel01,
                        contentDescription = stringResource(R.string.model_hub_search_clear),
                    )
                }
            }
        },
    )
}

/** 排序菜单；只在「发现」Tab 显示。 */
@Composable
internal fun HubSortMenu(
    sort: ModelHubSort,
    onSortChange: (ModelHubSort) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        AssistChip(
            onClick = { expanded = true },
            label = { Text(stringResource(sort.labelRes())) },
            trailingIcon = { Icon(HugeIcons.ArrowDown01, contentDescription = null) },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ModelHubSort.entries.forEach { item ->
                DropdownMenuItem(
                    text = { Text(stringResource(item.labelRes())) },
                    onClick = {
                        expanded = false
                        onSortChange(item)
                    },
                )
            }
        }
    }
}

internal fun ModelHubSort.labelRes(): Int = when (this) {
    ModelHubSort.RECOMMENDED -> R.string.model_hub_sort_recommended
    ModelHubSort.LATEST -> R.string.model_hub_sort_latest
}

/**
 * 模型源选择（**搜索与下载共用同一个源**）：hf-mirror / HuggingFace / ModelScope 三选一，选中后持久化。
 *
 * 三个源现在都支持搜索：HF 两个主机走 `GET /api/models`，ModelScope 走 `PUT /api/v1/dolphin/models`，
 * 所以这里不再过滤任何来源，也不再展示「某某没有搜索接口」的提示。
 * 同时提示回退顺序：首选源下载失败会按 hf-mirror → HuggingFace → ModelScope 自动回退，不会直接失败。
 */
@Composable
internal fun HubSourceSelector(
    selected: LocalModelSource,
    onSelect: (LocalModelSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(R.string.model_hub_search_source_title),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LocalModelSource.entries.forEach { source ->
                FilterChip(
                    selected = selected == source,
                    onClick = { onSelect(source) },
                    label = { Text(stringResource(source.labelRes())) },
                )
            }
        }
    }
}

/** 该源能否用于搜索。三个源都支持；保留函数供调用方作能力判断。 */
internal fun searchSourceSupported(@Suppress("UNUSED_PARAMETER") source: LocalModelSource): Boolean = true

internal fun LocalModelSource.labelRes(): Int = when (this) {
    LocalModelSource.HF_MIRROR -> R.string.model_hub_source_hf_mirror
    LocalModelSource.HUGGINGFACE -> R.string.model_hub_source_huggingface
    LocalModelSource.MODEL_SCOPE -> R.string.model_hub_source_modelscope
}

/**
 * 工具条按 Tab 分流：
 * - 发现：搜索 + 排序 + 模型源（搜索与下载共用）；
 * - 本机：只有筛选框（排序/刷新在本机 Tab 上无效，直接不渲染）。
 */
@Composable
internal fun ModelHubToolbar(
    tab: ModelHubTab,
    query: String,
    onQueryChange: (String) -> Unit,
    sort: ModelHubSort,
    onSortChange: (ModelHubSort) -> Unit,
    source: LocalModelSource,
    onSourceChange: (LocalModelSource) -> Unit,
    searching: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HubSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholderRes = if (tab == ModelHubTab.DISCOVER) {
                    R.string.model_hub_search_discover
                } else {
                    R.string.model_hub_search_on_device
                },
                searching = searching,
                modifier = Modifier.weight(1f),
            )
            if (tab == ModelHubTab.DISCOVER) {
                HubSortMenu(sort = sort, onSortChange = onSortChange)
            }
        }
        if (tab == ModelHubTab.DISCOVER) {
            HubSourceSelector(
                selected = source,
                onSelect = onSourceChange,
            )
        }
    }
}
