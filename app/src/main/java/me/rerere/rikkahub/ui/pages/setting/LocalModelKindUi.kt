package me.rerere.rikkahub.ui.pages.setting

import androidx.annotation.StringRes
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.localmodels.LocalModelKind

/**
 * 本地模型类型在界面上的集中文案映射。
 *
 * 列表徽标、详情面板与「本地模型设置」四类入口共用这一份映射，避免每处再写二元 if 而漏掉新增类型。
 * 类型是否具备本地推理实现由 [me.rerere.rikkahub.data.localmodels.hasLocalInference] 决定，
 * 文案只负责如实说明。
 */
@StringRes
internal fun LocalModelKind.labelRes(): Int = when (this) {
    LocalModelKind.CHAT -> R.string.local_models_kind_chat
    LocalModelKind.IMAGE -> R.string.local_models_kind_image
    LocalModelKind.EMBEDDING -> R.string.local_models_kind_embedding
}

/** 条目详情里的安装说明；没有本地推理实现的类型给出原因而不是可执行操作。 */
@StringRes
internal fun LocalModelKind.installedHintRes(): Int = when (this) {
    LocalModelKind.CHAT -> R.string.local_models_installed_chat_hint
    LocalModelKind.IMAGE -> R.string.local_models_installed_image_hint
    LocalModelKind.EMBEDDING -> R.string.local_models_installed_embedding_hint
}

/** 「本地模型设置」里四类模型入口的名称。 */
@StringRes
internal fun LocalModelKind.roleNameRes(): Int = when (this) {
    LocalModelKind.CHAT -> R.string.local_models_role_chat
    LocalModelKind.IMAGE -> R.string.local_models_role_image
    LocalModelKind.EMBEDDING -> R.string.local_models_role_embedding
}

/** 「本地模型设置」里四类模型入口的说明。 */
@StringRes
internal fun LocalModelKind.roleDescriptionRes(): Int = when (this) {
    LocalModelKind.CHAT -> R.string.local_models_role_chat_desc
    LocalModelKind.IMAGE -> R.string.local_models_role_image_desc
    LocalModelKind.EMBEDDING -> R.string.local_models_role_embedding_desc
}
