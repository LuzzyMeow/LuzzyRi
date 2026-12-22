package me.rerere.rikkahub.ui.pages.extensions.skills

import android.app.Application
import android.net.Uri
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
import me.rerere.rikkahub.data.files.FileUtils
import me.rerere.rikkahub.data.skills.InvalidSkillDir
import me.rerere.rikkahub.data.skills.SKILL_DISK_PACKAGE_MAX_FILES
import me.rerere.rikkahub.data.skills.SKILL_DISK_PACKAGE_MAX_FILE_BYTES
import me.rerere.rikkahub.data.skills.SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES
import me.rerere.rikkahub.data.skills.SkillImportConflictPolicy
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillPackageFiles
import me.rerere.rikkahub.data.skills.SkillValidator
import me.rerere.rikkahub.data.skills.SkillValidationException
import org.json.JSONArray
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.LinkedHashMap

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
            refreshSkills()
        }
    }

    private suspend fun refreshSkills() {
        controller.refresh()
    }

    fun deleteInvalidSkillDir(dirName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            skillManager.deleteInvalidSkillDir(dirName)
            refreshSkills()
        }
    }

    fun saveSkill(name: String, content: String, onResult: (Boolean) -> Unit) {
        saveSkill(
            name = name,
            content = content,
            conflictPolicy = SkillImportConflictPolicy.OVERWRITE,
            onResult = onResult,
        )
    }

    fun saveSkill(
        name: String,
        content: String,
        conflictPolicy: SkillImportConflictPolicy,
        onResult: (Boolean) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val success = runCatching {
                val saved = skillManager.importSkillMarkdown(
                    content = content,
                    sourceLabel = "manual",
                    conflictPolicy = conflictPolicy,
                    origin = "user",
                )
                if (name.isNotBlank()) saved.name == name || saved.name.startsWith("$name-") else true
            }.getOrDefault(false)
            refreshSkills()
            withContext(Dispatchers.Main) {
                onResult(success)
            }
        }
    }

    fun deleteSkill(skill: SkillMetadata) {
        viewModelScope.launch(Dispatchers.IO) {
            skillManager.deleteSkill(skill)
            refreshSkills()
        }
    }

    fun importSkillFromFile(
        uri: Uri,
        conflictPolicy: SkillImportConflictPolicy = SkillImportConflictPolicy.REJECT,
        onResult: (Boolean, String) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val fileName = FileUtils.getFileNameFromUri(context, uri).orEmpty()
                val importedNames = context.contentResolver.openInputStream(uri)?.use { raw ->
                    val input = BufferedInputStream(raw)
                    input.mark(16)
                    val magic = ByteArray(4).also { input.read(it) }
                    input.reset()
                    val looksZip = fileName.endsWith(".zip", ignoreCase = true) ||
                        magic.startsWithBytes(0x50, 0x4B, 0x03, 0x04) ||
                        magic.startsWithBytes(0x50, 0x4B, 0x05, 0x06) ||
                        magic.startsWithBytes(0x50, 0x4B, 0x07, 0x08)
                    if (looksZip) {
                        skillManager.importSkillZip(
                            input = input,
                            sourceLabel = fileName.ifBlank { "zip" },
                            conflictPolicy = conflictPolicy,
                        )
                    } else {
                        val bytes = input.readLimited(4 * 1024 * 1024, "SKILL.md")
                        val content = SkillPackageFiles.decodeUtf8Strict(bytes)
                            ?: error(context.getString(R.string.skills_page_import_error_read_file))
                        listOf(
                            skillManager.importSkillMarkdown(
                                content = content,
                                sourceLabel = fileName.ifBlank { "SKILL.md" },
                                conflictPolicy = conflictPolicy,
                            ).name,
                        )
                    }
                } ?: run {
                    withContext(Dispatchers.Main) {
                        onResult(false, context.getString(R.string.skills_page_import_error_read_file))
                    }
                    return@launch
                }

                refreshSkills()
                withContext(Dispatchers.Main) {
                    onResult(true, importedNames.joinToString())
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(
                        false,
                        e.message ?: context.getString(R.string.skills_page_unknown_error),
                    )
                }
            }
        }
    }

    fun importSkillFromGitHub(
        repoUrl: String,
        conflictPolicy: SkillImportConflictPolicy = SkillImportConflictPolicy.REJECT,
        onResult: (Boolean, String) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val info = parseGitHubUrl(repoUrl) ?: run {
                    withContext(Dispatchers.Main) {
                        onResult(false, context.getString(R.string.skills_page_import_error_invalid_github_url))
                    }
                    return@launch
                }

                val files = mutableListOf<Pair<String, String>>()
                val listed = listFilesRecursively(info.owner, info.repo, info.branch, info.path, info.path, files)
                if (!listed) {
                    withContext(Dispatchers.Main) {
                        onResult(false, context.getString(R.string.skills_page_import_error_github_list_failed))
                    }
                    return@launch
                }
                if (files.size > SKILL_DISK_PACKAGE_MAX_FILES) {
                    error("Skill 目录文件数超过 $SKILL_DISK_PACKAGE_MAX_FILES 上限")
                }
                val skillMdEntry = files.find { it.first == "SKILL.md" } ?: run {
                    withContext(Dispatchers.Main) {
                        onResult(false, context.getString(R.string.skills_page_import_error_no_skill_md))
                    }
                    return@launch
                }

                val skillMdBytes = downloadBytes(skillMdEntry.second) ?: run {
                    withContext(Dispatchers.Main) {
                        onResult(false, context.getString(R.string.skills_page_import_error_download_skill_md))
                    }
                    return@launch
                }

                SkillValidator.validate(skillMdBytes.toString(Charsets.UTF_8)).getOrElse {
                    withContext(Dispatchers.Main) { onResult(false, invalidFormatMessage("SKILL.md", it)) }
                    return@launch
                }

                val fileContents = LinkedHashMap<String, ByteArray>()
                var totalBytes = 0L
                for ((relativePath, downloadUrl) in files) {
                    val content = if (relativePath == "SKILL.md") skillMdBytes else downloadBytes(downloadUrl)
                    if (content == null) {
                        withContext(Dispatchers.Main) {
                            onResult(
                                false,
                                context.getString(R.string.skills_page_import_error_download_file, relativePath),
                            )
                        }
                        return@launch
                    }
                    if (content.size > SKILL_DISK_PACKAGE_MAX_FILE_BYTES) {
                        error("文件 $relativePath 超过单文件上限")
                    }
                    totalBytes += content.size
                    if (totalBytes > SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES) {
                        error("Skill 包总大小超过上限")
                    }
                    fileContents[relativePath] = content
                }

                val saved = skillManager.importSkillFiles(
                    files = fileContents,
                    sourceLabel = repoUrl,
                    conflictPolicy = conflictPolicy,
                    origin = "import",
                )

                refreshSkills()
                withContext(Dispatchers.Main) { onResult(true, saved.name) }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onResult(
                        false,
                        e.message ?: context.getString(R.string.skills_page_unknown_error),
                    )
                }
            }
        }
    }

    private fun invalidFormatMessage(path: String, error: Throwable): String {
        val reason = (error as? SkillValidationException)?.error
            ?.let { context.getString(it.messageRes, *it.formatArgs) }
            ?: error.message.orEmpty()
        return context.getString(R.string.skills_page_import_error_invalid_format, path, reason)
    }

    private fun ByteArray.startsWithBytes(vararg values: Int): Boolean {
        if (size < values.size) return false
        return values.indices.all { index -> (this[index].toInt() and 0xFF) == values[index] }
    }

    private fun InputStream.readLimited(maxBytes: Int, label: String): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = read(buffer)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) { "$label 超过 ${maxBytes / 1024 / 1024} MB 上限" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun listFilesRecursively(
        owner: String,
        repo: String,
        branch: String,
        dirPath: String,
        basePath: String,
        result: MutableList<Pair<String, String>>,
    ): Boolean {
        if (result.size > SKILL_DISK_PACKAGE_MAX_FILES) return false
        val apiUrl = "https://api.github.com/repos/$owner/$repo/contents/$dirPath?ref=$branch"
        val json = downloadBytes(apiUrl)?.toString(Charsets.UTF_8) ?: return false
        val array = JSONArray(json)
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val type = item.getString("type")
            val itemPath = item.getString("path")
            val relativePath = itemPath.removePrefix("$basePath/").removePrefix(basePath)
            when (type) {
                "file" -> {
                    val downloadUrl = item.optString("download_url").takeIf { it.isNotBlank() }
                        ?: return false
                    result.add(relativePath to downloadUrl)
                }
                "dir" -> {
                    val ok = listFilesRecursively(owner, repo, branch, itemPath, basePath, result)
                    if (!ok) return false
                }
            }
        }
        return true
    }

    private data class GitHubRepoInfo(
        val owner: String,
        val repo: String,
        val branch: String,
        val path: String,
    )

    private fun parseGitHubUrl(url: String): GitHubRepoInfo? {
        val trimmed = url.trim().trimEnd('/')
        val regex = Regex("""https://github\.com/([^/]+)/([^/]+)(?:/tree/([^/]+)(/.*)?)?""")
        val match = regex.matchEntire(trimmed) ?: return null
        val owner = match.groupValues[1]
        val repo = match.groupValues[2]
        val branch = match.groupValues[3].ifBlank { "HEAD" }
        val subPath = match.groupValues[4].trimStart('/')
        return GitHubRepoInfo(owner, repo, branch, subPath)
    }

    private fun downloadBytes(url: String): ByteArray? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        return try {
            val code = connection.responseCode
            if ((code == 403 || code == 429) && connection.getHeaderField("X-RateLimit-Remaining") == "0") {
                error(context.getString(R.string.skills_page_import_error_github_rate_limit))
            }
            if (code == 200) {
                connection.inputStream.use { it.readLimited(SKILL_DISK_PACKAGE_MAX_FILE_BYTES.toInt(), url) }
            } else {
                null
            }
        } finally {
            connection.disconnect()
        }
    }
}
