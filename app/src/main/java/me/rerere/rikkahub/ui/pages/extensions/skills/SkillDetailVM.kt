package me.rerere.rikkahub.ui.pages.extensions.skills

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.skills.SkillDocumentEditor
import me.rerere.rikkahub.data.skills.SkillDocumentValidator
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillPackageFiles
import me.rerere.rikkahub.data.skills.SkillRevisionRecord
import java.io.File
import kotlin.uuid.Uuid

data class SkillFile(
    val relativePath: String,
    val size: Long,
    val isText: Boolean = false,
) {
    val name: String get() = relativePath.substringAfterLast('/')
}

sealed class SkillFileNode {
    data class FileNode(val skillFile: SkillFile) : SkillFileNode()
    data class DirNode(
        val name: String,
        val relativePath: String,
        val children: List<SkillFileNode>,
    ) : SkillFileNode()
}

sealed class SkillFilePreview {
    data class Text(val content: String) : SkillFilePreview()
    data class Binary(
        val size: Long,
        val imageFile: File?,
    ) : SkillFilePreview()
    data class Error(val message: String) : SkillFilePreview()
}

class SkillDetailVM(
    private val context: Application,
    private val skillManager: SkillManager,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    private val _skill = MutableStateFlow<SkillMetadata?>(null)
    val skill = _skill.asStateFlow()

    private val _tree = MutableStateFlow<List<SkillFileNode>>(emptyList())
    val tree = _tree.asStateFlow()

    private val _readOnly = MutableStateFlow(false)
    val readOnly = _readOnly.asStateFlow()

    private val _history = MutableStateFlow<List<SkillRevisionRecord>>(emptyList())
    val history = _history.asStateFlow()

    private var skillName = ""

    fun init(name: String) {
        if (skillName == name) return
        skillName = name
        loadAll()
    }

    fun loadAll() {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = skillManager.findSkill(skillName) ?: run {
                _skill.value = null
                _tree.value = emptyList()
                _history.value = emptyList()
                return@launch
            }
            val files = runCatching {
                skillManager.listSkillFiles(loaded).map {
                    SkillFile(it.relativePath, it.size, it.isText)
                }
            }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) {
                _skill.value = loaded
                _readOnly.value = loaded.builtin
                _tree.value = buildTree(files, prefix = "")
                _history.value = if (loaded.builtin) {
                    emptyList()
                } else {
                    runCatching { skillManager.listSkillHistory(loaded.name) }.getOrDefault(emptyList())
                }
            }
        }
    }

    fun loadFiles() = loadAll()

    private fun buildTree(files: List<SkillFile>, prefix: String): List<SkillFileNode> {
        val (direct, nested) = files.partition { !it.relativePath.removePrefix(prefix).contains('/') }
        val dirs = nested
            .groupBy { it.relativePath.removePrefix(prefix).substringBefore('/') }
            .toSortedMap()
            .map { (dirName, children) ->
                val dirPath = prefix + dirName
                SkillFileNode.DirNode(dirName, dirPath, buildTree(children, "$dirPath/"))
            }
        val fileNodes = direct
            .sortedWith(compareBy({ it.relativePath != "SKILL.md" }, { it.name }))
            .map { SkillFileNode.FileNode(it) }
        return dirs + fileNodes
    }

    fun loadFilePreview(skillFile: SkillFile): SkillFilePreview {
        val current = _skill.value ?: return SkillFilePreview.Error("Skill 不存在")
        if (skillFile.isText) {
            val text = skillManager.readSkillText(current, skillFile.relativePath)
                ?: return SkillFilePreview.Error(context.getString(R.string.skill_detail_page_read_failed))
            return SkillFilePreview.Text(text)
        }
        val ext = skillFile.relativePath.substringAfterLast('.', "").lowercase()
        val image = ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "svg")
        val local = if (image) File(current.skillDir, skillFile.relativePath) else null
        return SkillFilePreview.Binary(skillFile.size, local)
    }

    fun readFile(skillFile: SkillFile): String {
        val current = _skill.value ?: return ""
        return skillManager.readSkillText(current, skillFile.relativePath).orEmpty()
    }

    fun saveFile(relativePath: String, content: String, onResult: (String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_readOnly.value) {
                withContext(Dispatchers.Main) {
                    onResult(context.getString(R.string.skill_detail_page_builtin_readonly))
                }
                return@launch
            }
            val current = _skill.value
            val error: String? = if (current == null) {
                context.getString(R.string.skill_detail_page_save_failed)
            } else {
                runCatching<String?> {
                    skillManager.saveSkillFileBytes(
                        skillName = current.name,
                        relativePath = relativePath,
                        bytes = content.toByteArray(Charsets.UTF_8),
                        expectedRevision = current.revision,
                        reason = "edit_file",
                    )
                    null
                }.getOrElse { error ->
                    error.message ?: context.getString(R.string.skill_detail_page_save_failed)
                }
            }
            if (error == null) loadAll()
            withContext(Dispatchers.Main) { onResult(error) }
        }
    }

    fun saveMetadata(
        description: String,
        license: String,
        compatibility: String,
        category: String,
        tags: List<String>,
        metadata: Map<String, Any?>,
        onResult: (String?) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_readOnly.value) {
                withContext(Dispatchers.Main) {
                    onResult(context.getString(R.string.skill_detail_page_builtin_readonly))
                }
                return@launch
            }
            val current = _skill.value
            val error = if (current == null) {
                context.getString(R.string.skill_detail_page_save_failed)
            } else {
                runCatching<String?> {
                    val content = skillManager.readSkillText(current, "SKILL.md")
                        ?: error(context.getString(R.string.skill_detail_page_save_failed))
                    val patched = SkillDocumentEditor.patch(
                        content = content,
                        description = description,
                        license = license,
                        compatibility = compatibility,
                        category = category,
                        tags = tags,
                        replaceMetadata = metadata,
                    )
                    val validation = SkillDocumentValidator.inspect(patched)
                    if (!validation.valid || validation.name != current.name) {
                        error(
                            validation.issues.firstOrNull()?.message
                                ?: context.getString(R.string.skill_detail_page_save_failed)
                        )
                    }
                    skillManager.saveSkillFileBytes(
                        skillName = current.name,
                        relativePath = "SKILL.md",
                        bytes = patched.toByteArray(Charsets.UTF_8),
                        expectedRevision = current.revision,
                        reason = "edit_metadata",
                    )
                    null
                }.getOrElse { error ->
                    error.message ?: context.getString(R.string.skill_detail_page_save_failed)
                }
            }
            if (error == null) loadAll()
            withContext(Dispatchers.Main) { onResult(error) }
        }
    }

    fun deleteFile(skillFile: SkillFile, onResult: (Boolean) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = _skill.value
            val success = current != null && !_readOnly.value &&
                skillManager.deleteSkillFile(
                    skillName = current.name,
                    relativePath = skillFile.relativePath,
                    expectedRevision = current.revision,
                )
            if (success) loadAll()
            withContext(Dispatchers.Main) { onResult(success) }
        }
    }

    fun setBinding(assistantId: Uuid, enabled: Boolean, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val error: String? = runCatching<String?> {
                settingsStore.update { settings ->
                    settings.copy(
                        assistants = settings.assistants.map { assistant ->
                            if (assistant.id == assistantId) {
                                assistant.copy(
                                    enabledSkills = if (enabled) {
                                        assistant.enabledSkills + skillName
                                    } else {
                                        assistant.enabledSkills - skillName
                                    },
                                )
                            } else {
                                assistant
                            }
                        },
                    )
                }
                null
            }.getOrElse { it.message ?: context.getString(R.string.skills_page_unknown_error) }
            withContext(Dispatchers.Main) { onResult(error) }
        }
    }

    fun copySkill(
        targetName: String,
        description: String?,
        onResult: (String?, String?) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            var copiedName: String? = null
            val error: String? = runCatching<String?> {
                val saved = skillManager.copySkill(
                    sourceName = skillName,
                    targetName = targetName,
                    description = description,
                    sourceLabel = "copy:$skillName",
                ) ?: error(context.getString(R.string.skill_detail_page_save_failed))
                copiedName = saved.skill.name
                null
            }.getOrElse { it.message ?: context.getString(R.string.skill_detail_page_save_failed) }
            withContext(Dispatchers.Main) { onResult(error, copiedName) }
        }
    }

    fun restoreRevision(revision: String, onResult: (String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = _skill.value
            val error = if (current == null || current.builtin) {
                context.getString(R.string.skill_detail_page_builtin_readonly)
            } else {
                runCatching<String?> {
                    skillManager.restoreSkillRevision(current, revision)
                        ?: error(context.getString(R.string.skill_detail_page_save_failed))
                    null
                }.getOrElse { it.message ?: context.getString(R.string.skill_detail_page_save_failed) }
            }
            if (error == null) loadAll()
            withContext(Dispatchers.Main) { onResult(error) }
        }
    }
}
