package me.rerere.rikkahub.ui.pages.knowledge

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.repository.KnowledgeRepository

/**
 * 库列表页的数据源。
 *
 * 只用 Room 的 Flow 驱动（`docs/knowledge-base-ui.md` §1.3：不轮询），分组与库两张表在这里
 * 合成 [groupKnowledgeSections] 需要的两路数据，UI 侧不再做聚合。
 *
 * 刻意不继承 `ViewModel`：Koin 的 `viewModelModule` 不在本任务的允许修改范围内，
 * 因此改由页面用 `remember` + `rememberCoroutineScope` 持有。状态本身全部来自 Room 的 Flow，
 * 组合重建后重新订阅即可，不依赖 ViewModel 的跨配置变更存活。
 */
class KnowledgeBaseListVM(
    private val repository: KnowledgeRepository,
    private val scope: CoroutineScope,
) {

    /** 分组与库的合并快照。UI 用 [groupKnowledgeSections] 切段。 */
    val state: StateFlow<KnowledgeListState> = combine(
        repository.groupsFlow(),
        repository.basesFlow(),
    ) { groups, bases ->
        KnowledgeListState(groups = groups, bases = bases)
    }.stateIn(
        scope,
        SharingStarted.WhileSubscribed(5_000),
        KnowledgeListState(),
    )

    fun createGroup(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        scope.launch { repository.createGroup(trimmed) }
    }

    fun renameGroup(id: String, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        scope.launch { repository.renameGroup(id, trimmed) }
    }

    /** 删分组不删库：外键 `SET_NULL` 会把库落到「未分组」。 */
    fun deleteGroup(id: String) {
        scope.launch { repository.deleteGroup(id) }
    }

    fun createBase(name: String, groupId: String?) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        scope.launch { repository.createBase(trimmed, groupId) }
    }

    fun renameBase(base: KnowledgeBaseEntity, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == base.name) return
        scope.launch { repository.updateBase(base.copy(name = trimmed)) }
    }

    fun moveBase(base: KnowledgeBaseEntity, groupId: String?) {
        if (base.groupId == groupId) return
        scope.launch { repository.updateBase(base.copy(groupId = groupId)) }
    }

    fun deleteBase(id: String) {
        scope.launch { repository.deleteBase(id) }
    }
}

data class KnowledgeListState(
    val groups: List<KnowledgeBaseGroupEntity> = emptyList(),
    val bases: List<KnowledgeBaseEntity> = emptyList(),
) {
    val sections: List<KnowledgeGroupSection> get() = groupKnowledgeSections(groups, bases)
    val isEmpty: Boolean get() = bases.isEmpty()
}
