package me.rerere.rikkahub.data.ai.transformers

import android.util.Log
import kotlinx.coroutines.CancellationException
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.WorkspaceShellStatus
import org.koin.java.KoinJavaComponent.getKoin
import java.io.ByteArrayOutputStream
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap

/**
 * Workspace 系统提示注入转换器
 *
 * 当助手绑定了一个 shell 已就绪的 workspace 时, 在系统提示词中追加一段引导,
 * 让模型了解 workspace 环境与 workspace_* 工具的使用方式。
 * 提示中包含实际使用的 shell 与发行版, 避免模型默认按 bash / apt 来写命令。
 * 本地工作区同时读取 ~/.agents、/workspace 和会话当前目录中的 AGENTS.md 作为工作区指令。
 * 远程工作区不读取 AGENTS.md, shell 与发行版读到一次后缓存 (见 [RemoteEnvironmentCache]),
 * 连不上时只注入一段说明, 不阻塞对话。
 */
class WorkspaceReminderTransformer(
    private val workspaceRepository: WorkspaceRepository,
) : InputMessageTransformer {
    private val remoteEnvironments = RemoteEnvironmentCache()

    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (ctx.rpAnalysisPhase) return messages
        val workspaceId = ctx.assistant.workspaceId?.toString() ?: return messages
        val workspace = workspaceRepository.getById(workspaceId) ?: return messages
        // 与 ChatToolFactory.createWorkspaceToolsIfReady 保持一致: 仅在 shell 就绪时注入
        if (workspace.shellStatus != WorkspaceShellStatus.READY.name) return messages
        val layout = workspaceRepository.layout(workspaceId) ?: return messages

        val prompt = if (workspace.isSsh()) {
            val environment = remoteEnvironments.get(workspaceId, workspace.sshConfig) {
                // shell 探测需要连接, 失败时不再读发行版, 以免再等一次超时
                RemoteEnvironment(shell = workspaceRepository.shell(workspaceId), distro = readDistroName(workspaceId))
            }.getOrElse { e ->
                Log.w("WorkspaceReminder", "Workspace unreachable: $workspaceId", e)
                return messages.withWorkspacePrompt(buildUnreachablePrompt(workspace, layout, e))
            }
            buildSshWorkspacePrompt(workspace, layout, environment.shell, environment.distro)
        } else {
            buildWorkspacePrompt(
                workspace = workspace,
                shell = workspaceRepository.shell(workspaceId),
                distro = readDistroName(workspaceId),
            ) + buildStaticAgentsPrompt(workspaceId)
        }
        val withStatic = messages.withWorkspacePrompt(prompt)
        // 当前目录和该目录下的 AGENTS.md 会随目录切换变化，放到消息尾部而不是改动 system 前缀，
        // 避免同一会话在提示词缓存中从头失效。
        val cwdContext = buildWorkspaceCwdContext(
            workspaceId = if (workspace.isSsh()) null else workspaceId,
            cwd = ctx.workspaceCwd,
        )
        val uploadIndex = if (workspace.isSsh()) null else loadUploadFileIndex()
        return withStatic
            .withWorkspaceCwdReminder(cwdContext)
            .withUploadFilesReminder(uploadIndex)
    }

    private suspend fun loadUploadFileIndex(): String? {
        val filesManager = runCatching { getKoin().get<FilesManager>() }.getOrNull() ?: return null
        val files = runCatching { filesManager.list(FileFolders.UPLOAD) }.getOrNull() ?: return null
        return buildUploadFileIndex(files.mapNotNull { toUploadIndexItem(it) })
    }

    private fun toUploadIndexItem(entity: ManagedFileEntity): UploadFileIndexItem? {
        val relative = entity.relativePath
        if (!relative.startsWith("${FileFolders.UPLOAD}/")) return null
        val fileName = relative.removePrefix("${FileFolders.UPLOAD}/")
        if (fileName.isBlank()) return null
        return UploadFileIndexItem(
            displayName = entity.displayName,
            uploadPath = "/upload/$fileName",
            sizeBytes = entity.sizeBytes,
            mimeType = entity.mimeType,
        )
    }

    private suspend fun buildStaticAgentsPrompt(workspaceId: String): String {
        val instructions = STATIC_AGENTS_PATHS.mapNotNull { path ->
            readRootfsText(workspaceId, path, MAX_AGENTS_BYTES)?.let { path to it }
        }
        return renderAgentsInstructions(instructions)
    }

    private suspend fun buildWorkspaceCwdContext(
        workspaceId: String?,
        cwd: String?,
    ): String? {
        val normalizedCwd = cwd?.trim()?.takeIf(String::isNotEmpty)
        val cwdAgents = workspaceId?.let { id ->
            readCwdAgents(id, normalizedCwd)
        }
        return buildWorkspaceCwdPrompt(
            cwd = normalizedCwd,
            agentsPath = cwdAgents?.first,
            agentsContent = cwdAgents?.second,
        )
    }

    private suspend fun readCwdAgents(workspaceId: String, cwd: String?): Pair<String, String>? {
        // ProotShellRunner 将 HOME 固定为 /root；相对 PWD 按 /workspace 解析。
        val workingDirectory = Paths.get(WorkspaceManager.ROOTFS_WORKSPACE_DIR)
            .resolve(cwd?.takeIf(String::isNotBlank) ?: ".")
            .normalize()
        val path = workingDirectory.resolve("AGENTS.md").toString()
        if (path in STATIC_AGENTS_PATHS) return null
        return readRootfsText(workspaceId, path, MAX_AGENTS_BYTES)?.let { content -> path to content }
    }

    private suspend fun readDistroName(workspaceId: String): String? =
        OS_RELEASE_PATHS.firstNotNullOfOrNull { path ->
            readRootfsText(workspaceId, path, MAX_OS_RELEASE_BYTES)?.let(::parseOsReleaseName)
        }

    // 文件不存在、过大或不可读时返回 null, 不影响提示词的其余部分
    private suspend fun readRootfsText(workspaceId: String, path: String, maxBytes: Long): String? =
        try {
            val size = workspaceRepository.absoluteFileSize(workspaceId, path)
            require(size <= maxBytes) { "$path exceeds $maxBytes bytes" }
            val content = ByteArrayOutputStream().use { output ->
                workspaceRepository.exportAbsoluteFile(workspaceId, path, output)
                output.toString(Charsets.UTF_8.name())
            }
            content.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("WorkspaceReminder", "Skipping workspace file: $path", e)
            null
        }

    private companion object {
        const val MAX_AGENTS_BYTES = 64L * 1024
        const val MAX_OS_RELEASE_BYTES = 16L * 1024
        val OS_RELEASE_PATHS = listOf("/etc/os-release", "/usr/lib/os-release")
        val STATIC_AGENTS_PATHS = listOf(
            "${WorkspaceManager.ROOTFS_HOME_DIR}/.agents/AGENTS.md",
            "${WorkspaceManager.ROOTFS_WORKSPACE_DIR}/AGENTS.md",
        )
    }
}

// 追加到第一条 system 消息; 若不存在则插入一条。重复调用同一份提醒时不叠加。
internal fun List<UIMessage>.withWorkspacePrompt(prompt: String): List<UIMessage> {
    if (prompt.isBlank()) return this
    val systemIndex = indexOfFirst { it.role == MessageRole.SYSTEM }
    if (systemIndex >= 0) {
        val system = this[systemIndex]
        val existing = system.parts
            .filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n\n") { it.text }
        if (existing.contains(prompt)) return this
        return toMutableList().apply {
            this[systemIndex] = system
                .appendText("\n\n$prompt")
                .copy(isSynthetic = true)
        }
    }
    return listOf(UIMessage.system(prompt).copy(isSynthetic = true)) + this
}

// 易变提醒固定放在消息列表末尾并去重：同内容不追加第二条，换了目录/内容就替换旧的尾巴。
internal fun List<UIMessage>.withWorkspaceCwdReminder(cwdContext: String?): List<UIMessage> {
    if (cwdContext.isNullOrBlank()) return this
    val last = lastOrNull()
    if (last != null && last.isWorkspaceCwdReminder() && last.cwdReminderText() == cwdContext.trim()) {
        return this
    }
    return filterNot { it.isWorkspaceCwdReminder() } + UIMessage.user(cwdContext).copy(isSynthetic = true)
}

internal data class UploadFileIndexItem(
    val displayName: String,
    val uploadPath: String,
    val sizeBytes: Long,
    val mimeType: String = "",
)

private const val MAX_UPLOAD_INDEX_ENTRIES = 40
private const val MAX_UPLOAD_INDEX_CHARS = 4_000

internal fun buildUploadFileIndex(
    items: List<UploadFileIndexItem>,
    maxEntries: Int = MAX_UPLOAD_INDEX_ENTRIES,
    maxChars: Int = MAX_UPLOAD_INDEX_CHARS,
): String? {
    val valid = items
        .filter { it.uploadPath.startsWith("/upload/") && it.uploadPath.length > "/upload/".length }
        .sortedWith(compareBy({ it.displayName.lowercase() }, { it.uploadPath }))
    if (valid.isEmpty()) return null
    val builder = StringBuilder()
    builder.appendLine("<upload_files>")
    builder.appendLine("User-uploaded files mounted read-only at /upload (original name → current path):")
    var shown = 0
    for (item in valid) {
        if (shown >= maxEntries) break
        val line = "- \"${escapeUploadIndexText(item.displayName, 160)}\" → ${escapeUploadIndexText(item.uploadPath, 220)}" +
            " (${item.sizeBytes} bytes" +
            item.mimeType.takeIf { it.isNotBlank() }?.let { ", ${escapeUploadIndexText(it, 80)}" }.orEmpty() +
            ")"
        if (builder.length + line.length + 16 > maxChars) break
        builder.appendLine(line)
        shown++
    }
    if (shown == 0) return null
    val omitted = valid.size - shown
    if (omitted > 0) {
        val note = "- …and $omitted more upload file(s) not shown; list /upload with workspace tools if needed."
        if (builder.length + note.length + 24 <= maxChars) builder.appendLine(note)
    }
    builder.append("</upload_files>")
    val text = builder.toString()
    return if (text.length <= maxChars) text else null
}

private fun escapeUploadIndexText(value: String, maxChars: Int): String {
    val sanitized = buildString {
        for (ch in value) {
            if (ch.isISOControl()) append(' ')
            else append(ch)
        }
    }.trim().take(maxChars)
    return sanitized
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

private fun UIMessage.isUploadFilesReminder(): Boolean =
    role == MessageRole.USER && isSynthetic &&
        parts.any { it is UIMessagePart.Text && it.text.trimStart().startsWith("<upload_files>") }

private fun UIMessage.uploadFilesReminderText(): String =
    parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }.trim()

internal fun List<UIMessage>.withUploadFilesReminder(uploadIndex: String?): List<UIMessage> {
    if (uploadIndex.isNullOrBlank()) return this
    val normalized = uploadIndex.trim()
    if (any { it.isUploadFilesReminder() && it.uploadFilesReminderText() == normalized }) return this
    return filterNot { it.isUploadFilesReminder() } + UIMessage.user(normalized).copy(isSynthetic = true)
}

private fun UIMessage.isWorkspaceCwdReminder(): Boolean =
    role == MessageRole.USER && isSynthetic &&
        parts.any { it is UIMessagePart.Text && it.text.trimStart().startsWith("<workspace_cwd>") }

private fun UIMessage.cwdReminderText(): String =
    parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }.trim()

/** 远程工作区提示词里描述的执行环境 */
internal data class RemoteEnvironment(val shell: String, val distro: String?)

/**
 * 按工作区缓存远程执行环境。
 *
 * 读一次要好几次网络往返, 而每一步请求都要构建提示词; 远程环境很少变化, 读到后就一直沿用, 直到连接配置改变。
 * 连不上的结果只保留 [failureTtlMillis]: 期间的后续步骤不必每步都等连接超时, 过期后再重新尝试。
 */
internal class RemoteEnvironmentCache(
    private val failureTtlMillis: Long = DEFAULT_FAILURE_TTL_MS,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Entry(val config: String?, val result: Result<RemoteEnvironment>, val loadedAt: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    suspend fun get(
        workspaceId: String,
        config: String?,
        load: suspend () -> RemoteEnvironment,
    ): Result<RemoteEnvironment> {
        entries[workspaceId]
            ?.takeIf { it.config == config && (it.result.isSuccess || now() - it.loadedAt < failureTtlMillis) }
            ?.let { return it.result }
        val result = try {
            Result.success(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        entries[workspaceId] = Entry(config, result, now())
        return result
    }

    private companion object {
        const val DEFAULT_FAILURE_TTL_MS = 60_000L
    }
}

private const val MAX_DISTRO_NAME_LENGTH = 80

/** 从 os-release 内容中取发行版名称, 优先 PRETTY_NAME, 其次 NAME + VERSION_ID */
internal fun parseOsReleaseName(content: String): String? {
    val values = content.lineSequence()
        .map { it.trim() }
        .filter { !it.startsWith("#") && it.indexOf('=') > 0 }
        .associate { line ->
            line.substringBefore('=') to line.substringAfter('=').trim().removeSurrounding("\"").removeSurrounding("'")
        }
    val name = values["PRETTY_NAME"]?.takeIf { it.isNotBlank() }
        ?: listOfNotNull(values["NAME"], values["VERSION_ID"]).joinToString(" ")
    // 内容来自 Rootfs 内的文件, 拼进系统提示前去掉控制字符并限制长度
    return name.filterNot { it.isISOControl() }.trim().take(MAX_DISTRO_NAME_LENGTH).ifBlank { null }
}

private fun renderAgentsInstructions(instructions: List<Pair<String, String>>): String {
    if (instructions.isEmpty()) return ""
    return buildString {
        appendLine()
        appendLine()
        appendLine("<workspace_instructions>")
        appendLine("Follow the AGENTS.md instructions below.")
        instructions.forEach { (path, content) ->
            appendLine()
            appendLine("AGENTS.md source: $path")
            appendLine(content)
        }
        append("</workspace_instructions>")
    }
}

internal fun buildWorkspaceCwdPrompt(
    cwd: String?,
    agentsPath: String?,
    agentsContent: String?,
): String? {
    if (cwd.isNullOrBlank() && (agentsPath == null || agentsContent == null)) return null
    return buildString {
        appendLine("<workspace_cwd>")
        if (!cwd.isNullOrBlank()) {
            appendLine(
                "Current working directory: `$cwd`. Use this as the default context for file operations and shell commands."
            )
        }
        if (agentsPath != null && agentsContent != null) {
            appendLine("Follow the AGENTS.md instructions below.")
            appendLine("AGENTS.md source: $agentsPath")
            appendLine(agentsContent)
        }
        append("</workspace_cwd>")
    }
}

internal fun buildWorkspacePrompt(
    workspace: WorkspaceEntity,
    shell: String,
    distro: String?,
): String = buildString {
    appendLine("<workspace>")
    appendLine(
        "You have access to a persistent Linux workspace named \"${workspace.name}\", running in a sandboxed proot rootfs environment."
    )
    appendLine(
        "- The workspace files area is mounted at `/workspace`. Use it as your working directory; files written there persist across turns of this conversation."
    )
    appendLine(
        "- All paths passed to workspace tools must be absolute and inside the Rootfs (for example `/workspace/notes.md`)."
    )
    if (distro != null) {
        appendLine(
            "- The Rootfs distribution is $distro. Use its native package manager when you need to install missing tools."
        )
    }
    appendShellLine(shell)
    appendLine("- Available tools:")
    appendLine("  - `workspace_read_file`: read file contents.")
    appendLine(
        "  - `workspace_write_file` / `workspace_edit_file`: create files, or make precise edits to existing files."
    )
    appendLine("  - `workspace_shell`: run shell commands (the files area is mounted at /workspace).")
    appendLine(
        "  - `workspace_shell_output` / `workspace_shell_kill`: read the output of, or stop, a command started with `run_in_background`."
    )
    appendLine(
        "- Start long-running commands such as dev servers, watchers or long builds with `run_in_background` instead of appending `&`: processes left running with `&` are killed when the shell call returns. When a background command finishes you are notified with its exit code and the last lines of its output, so do not poll it; keep working on anything that does not depend on it, or end your reply if there is nothing else to do."
    )
    appendLine(
        "- Prefer `workspace_shell` for tasks that standard Unix tools handle well, and prefer `workspace_edit_file` for targeted edits over rewriting whole files."
    )
    appendLine(
        "- The skills directory is mounted at `/skills`. Each skill is a subdirectory `/skills/<skill-name>/` containing a `SKILL.md` (with `name` and `description` frontmatter) plus any supporting files. Read a skill's `SKILL.md` before using it, and follow its instructions."
    )
    appendLine(
        "- Built-in skills shipped with the app are mounted at `/builtin_skills/<skill-name>/` with the same layout. Treat `/builtin_skills` as READ-ONLY: you may read files and run scripts there, but never modify, overwrite, or delete anything. A skill in `/skills` with the same name overrides the built-in one."
    )
    appendLine(
        "- Files the user uploaded are mounted at `/upload`. Treat `/upload` as READ-ONLY: read uploaded files from `/upload/<file-name>`, but never modify, overwrite, or delete anything there. If you need to change an uploaded file, copy it into `/workspace` first and edit the copy. A bounded index of current uploads is appended in the `<upload_files>` reminder; physical names are cleaned from the original names and may carry a numeric suffix."
    )
    val storageMounts = workspace.storageMountList()
    if (storageMounts.isNotEmpty()) {
        appendLine(
            "- The user mounted these directories from the phone's shared storage at the same paths, so files there are the user's real files (also visible to other apps). Be careful when modifying or deleting anything there:"
        )
        storageMounts.forEach { mount ->
            appendLine("  - `${mount.path}`")
        }
        // 实测: 共享存储 (FUSE) 拒绝建软链接; PRoot 的 link2symlink 模拟硬链接时会先把原文件改名成 .l2s.*,
        // 建软链接失败后不回滚, 原文件名就消失了
        appendLine(
            "  These directories are on Android shared storage, which supports neither symbolic nor hard links. Never run `ln` there: a failed hard link renames the original file to a hidden `.l2s.*` file. Tools that create links (such as git, which hard-links object files, or package managers) can break there, so run them in `/workspace` and copy the results back."
        )
    }
    append("</workspace>")
}

private fun buildSshWorkspacePrompt(
    workspace: WorkspaceEntity,
    layout: WorkspaceLayout,
    shell: String,
    distro: String?,
): String = buildString {
    val address = workspace.sshSettings()?.let { "${it.username}@${it.host}" } ?: "the remote host"
    appendLine("<workspace>")
    appendLine(
        "You have access to a persistent remote workspace named \"${workspace.name}\" on a real machine, reached over SSH as `$address`."
    )
    appendLine(
        "- The workspace directory is `${layout.workspaceDir}`. Use it as your working directory; files written there persist across turns of this conversation."
    )
    appendLine(
        "- All paths passed to workspace tools must be absolute paths on the remote machine (for example `${layout.workspaceDir}/notes.md`)."
    )
    appendLine(
        "- This is not a sandbox: commands run with the SSH user's real permissions and can affect other data and services on the machine. Avoid destructive or system-wide changes unless the user asks for them."
    )
    if (distro != null) {
        appendLine("- The remote operating system is $distro.")
    }
    appendShellLine(shell)
    appendLine("- Available tools:")
    appendLine("  - `workspace_read_file`: read file contents.")
    appendLine("  - `workspace_shell`: run shell commands on the remote machine (defaults to the workspace directory).")
    appendLine(
        "- There are no file write or edit tools in this workspace. Create and modify files with `workspace_shell`, for example a quoted heredoc (`cat > file <<'EOF'`) for new content, or `sed`, `patch` or a short script for targeted edits. Prefer targeted edits over rewriting whole files."
    )
    append("</workspace>")
}

private fun buildUnreachablePrompt(workspace: WorkspaceEntity, layout: WorkspaceLayout, error: Throwable): String =
    buildString {
        val address = workspace.sshSettings()?.let { "${it.username}@${it.host}" }
        appendLine("<workspace>")
        appendLine(
            "You are bound to a workspace named \"${workspace.name}\"" +
                (address?.let { " on `$it`" } ?: "") +
                " with directory `${layout.workspaceDir}`, but it is currently unreachable: ${error.message}"
        )
        appendLine(
            "- Workspace tools will fail until the connection is restored. If the user asks you to work in the workspace, tell them it is unreachable."
        )
        append("</workspace>")
    }

private fun StringBuilder.appendShellLine(shell: String) {
    if (shell.substringAfterLast('/') == "bash") {
        appendLine("- `workspace_shell` runs commands with `$shell`.")
    } else {
        appendLine(
            "- `workspace_shell` runs commands with `$shell`, a POSIX shell. Bash is not installed, so avoid bash-only syntax such as arrays, here-strings (`<<<`) and brace expansion."
        )
    }
}

private fun UIMessage.appendText(extra: String): UIMessage {
    val updatedParts = parts.toMutableList()
    val firstTextIndex = updatedParts.indexOfFirst { it is UIMessagePart.Text }
    if (firstTextIndex >= 0) {
        val text = updatedParts[firstTextIndex] as UIMessagePart.Text
        updatedParts[firstTextIndex] = text.copy(text = text.text + extra)
    } else {
        updatedParts.add(UIMessagePart.Text(extra))
    }
    return copy(parts = updatedParts)
}
