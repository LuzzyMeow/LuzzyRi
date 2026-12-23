package me.rerere.rikkahub.ui.pages.extensions.skills

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.skills.InvalidSkillDir
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata

internal data class SkillsSnapshot(
    val skills: List<SkillMetadata>,
    val invalidSkillDirs: List<InvalidSkillDir> = emptyList(),
)

internal sealed interface SkillsUiState {
    data object Loading : SkillsUiState

    data class Loaded(
        val skills: List<SkillMetadata>,
        val invalidSkillDirs: List<InvalidSkillDir> = emptyList(),
        val refreshing: Boolean = false,
        val refreshError: String? = null,
    ) : SkillsUiState

    data class Failed(val message: String) : SkillsUiState
}

/**
 * 技能页加载状态机：有完整缓存时渲染首帧为 Loaded，后台刷新完成再更新；
 * 首次无缓存必须保持 Loading，只有加载完成且确实为空才进入 Loaded(emptyList())。
 */
internal class SkillsStateController(
    private val cachedSkills: () -> List<SkillMetadata>?,
    private val loadSnapshot: suspend () -> SkillsSnapshot,
    private val errorMessage: (Throwable) -> String,
) {
    private val _state = MutableStateFlow<SkillsUiState>(
        cachedSkills()?.let { SkillsUiState.Loaded(skills = it) } ?: SkillsUiState.Loading
    )
    val state: StateFlow<SkillsUiState> = _state.asStateFlow()

    suspend fun refresh() {
        val before = _state.value
        _state.value = when (before) {
            is SkillsUiState.Loaded -> before.copy(refreshing = true, refreshError = null)
            is SkillsUiState.Failed -> SkillsUiState.Loading
            SkillsUiState.Loading -> SkillsUiState.Loading
        }
        try {
            val snapshot = loadSnapshot()
            _state.value = SkillsUiState.Loaded(
                skills = snapshot.skills,
                invalidSkillDirs = snapshot.invalidSkillDirs,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            val latest = _state.value
            _state.value = if (latest is SkillsUiState.Loaded) {
                latest.copy(refreshing = false, refreshError = errorMessage(error))
            } else {
                SkillsUiState.Failed(errorMessage(error))
            }
        }
    }

    /** 外部预热/刷新写入 SkillManager 缓存时同步页面；正在刷新时交给 refresh() 更新最终结果。 */
    fun applyCachedSkills(skills: List<SkillMetadata>) {
        when (val current = _state.value) {
            is SkillsUiState.Loaded -> if (!current.refreshing && current.skills != skills) {
                _state.value = current.copy(skills = skills)
            }
            else -> _state.value = SkillsUiState.Loaded(skills = skills)
        }
    }
}

class SkillsVM(
    private val context: Application,
    private val skillManager: SkillManager,
) : ViewModel() {
    private val controller = SkillsStateController(
        cachedSkills = { skillManager.cachedSkills() },
        loadSnapshot = {
            val skills = skillManager.pruneOrphanedEnabledSkills()
            SkillsSnapshot(
                skills = skills,
                invalidSkillDirs = skillManager.listInvalidSkillDirs(),
            )
        },
        errorMessage = { error ->
            error.message ?: context.getString(R.string.skills_page_load_failed)
        },
    )
    internal val uiState: StateFlow<SkillsUiState> = controller.state

    init {
        loadSkills()
        viewModelScope.launch {
            skillManager.cachedSkillsFlow.collect { cached ->
                if (cached != null) controller.applyCachedSkills(cached)
            }
        }
    }

    fun retry() {
        loadSkills()
    }

    private fun loadSkills() {
        viewModelScope.launch(Dispatchers.IO) {
            controller.refresh()
        }
    }

    fun deleteInvalidSkillDir(dirName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            skillManager.deleteInvalidSkillDir(dirName)
            controller.refresh()
        }
    }

    fun deleteSkill(skill: SkillMetadata) {
        viewModelScope.launch(Dispatchers.IO) {
            skillManager.deleteSkill(skill)
            controller.refresh()
        }
    }
}
