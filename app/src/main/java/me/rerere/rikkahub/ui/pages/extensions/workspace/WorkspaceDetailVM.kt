package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.SshEnvironment
import me.rerere.workspace.TermexStatus
import me.rerere.workspace.WorkspaceCommandResult
import me.rerere.workspace.WorkspaceFileEntry
import me.rerere.workspace.RootfsInstallProgress
import java.io.File
import java.io.InputStream
import java.io.OutputStream

class WorkspaceDetailVM(
    private val id: String,
    private val repository: WorkspaceRepository,
    private val terminalSessionManager: WorkspaceTerminalSessionManager,
) : ViewModel() {
    private val _state = MutableStateFlow(WorkspaceDetailState())
    val state = _state.asStateFlow()

    private var pendingExport: List<WorkspaceFileEntry>? = null

    private val _terminalState = MutableStateFlow(WorkspaceTerminalState())
    val terminalState = _terminalState.asStateFlow()

    private val _settingsError = MutableStateFlow<String?>(null)
    val settingsError = _settingsError.asStateFlow()

    fun dismissSettingsError() {
        _settingsError.value = null
    }

    /** 一次性的用户提示（Toast），例如切换类型后本地文件不再可见 */
    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()

    fun dismissNotice() {
        _notice.value = null
    }

    init {
        loadWorkspace()
        refresh()
        refreshTermexStatus()
    }

    fun prepareBatchExport(entries: List<WorkspaceFileEntry>): Boolean {
        val files = entries.filterNot { it.isDirectory }
        if (pendingExport != null || state.value.exporting || files.isEmpty()) return false
        pendingExport = files
        return true
    }

    fun dismissExportResult() {
        _state.update { it.copy(exportResult = null) }
    }

    fun exportFilesToDirectory(treeUri: Uri?, resolver: ContentResolver) {
        val entries = pendingExport.also { pendingExport = null } ?: return
        if (treeUri == null) return
        _state.update {
            it.copy(
                exporting = true,
                exportCompleted = 0,
                exportTotal = entries.size,
                exportResult = null
            )
        }
        viewModelScope.launch {
            var succeeded = 0
            val failures = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    val parent = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri)
                    )
                    entries.forEachIndexed { index, entry ->
                        ensureActive()
                        var destination: Uri? = null
                        try {
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                                entry.name.substringAfterLast('.', "").lowercase()
                            ) ?: "application/octet-stream"
                            val document = DocumentsContract.createDocument(resolver, parent, mime, entry.name)
                                ?: error("无法创建目标文件")
                            destination = document
                            val output = resolver.openOutputStream(document) ?: error("无法打开目标文件")
                            output.use { repository.exportFile(id, entry.path, it) }
                            succeeded++
                            destination = null
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            failures += "${entry.name}：${error.message ?: "导出失败"}"
                        } finally {
                            // 只清理本次创建但未完整写入的文件。
                            destination?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                        }
                        _state.update { it.copy(exportCompleted = index + 1) }
                    }
                }
                _state.update {
                    it.copy(exportResult = buildString {
                        append("已导出 $succeeded/${entries.size} 个文件")
                        if (failures.isNotEmpty()) append("\n\n" + failures.joinToString("\n"))
                    })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(exportResult = "导出失败：${error.message}") }
            } finally {
                _state.update { it.copy(exporting = false) }
            }
        }
    }

    fun open(entry: WorkspaceFileEntry) {
        if (!entry.isDirectory) return
        _state.update { it.copy(path = entry.path, entries = emptyList(), error = null) }
        refresh()
    }

    fun goUp() {
        val path = state.value.path
        if (path.isBlank()) return
        _state.update {
            it.copy(
                path = path.substringBeforeLast('/', missingDelimiterValue = ""),
                entries = emptyList(),
                error = null,
            )
        }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching {
                repository.listFiles(id = id, path = state.value.path)
            }.onSuccess { entries ->
                _state.update { it.copy(entries = entries, loading = false) }
            }.onFailure { error ->
                _state.update {
                    it.copy(
                        entries = emptyList(),
                        loading = false,
                        error = error.message ?: "加载工作区文件失败",
                    )
                }
            }
        }
    }

    fun delete(entry: WorkspaceFileEntry) {
        viewModelScope.launch {
            runCatching {
                repository.deleteFile(
                    id = id,
                    path = entry.path,
                    recursive = entry.isDirectory,
                )
            }.onSuccess {
                refresh()
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "删除失败") }
            }
        }
    }

    fun importFile(inputStream: InputStream, fileName: String) {
        viewModelScope.launch {
            runCatching {
                repository.importFile(
                    id = id,
                    destinationPath = state.value.path,
                    fileName = fileName,
                    inputStream = inputStream,
                )
            }.onSuccess {
                refresh()
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "导入文件失败") }
            }
        }
    }

    fun exportFile(entry: WorkspaceFileEntry, outputStream: OutputStream) {
        viewModelScope.launch {
            runCatching {
                repository.exportFile(id, entry.path, outputStream)
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "导出文件失败") }
            }
        }
    }

    suspend fun resolveImageFile(entry: WorkspaceFileEntry): File =
        repository.resolveFile(id, entry.path)

    /**
     * 把文件导出到 cacheDir 的临时文件, 完成后回调 [onReady].
     * 供分享 / 图片预览 / 交给系统应用打开等复用 (它们都需要一个 FileProvider 可访问的真实 File).
     */
    fun exportToCacheFile(entry: WorkspaceFileEntry, cacheDir: File, onReady: (File) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val dir = File(cacheDir, "workspace_share").apply { mkdirs() }
                val file = File(dir, entry.name)
                file.outputStream().use { output ->
                    repository.exportFile(id, entry.path, output)
                }
                file
            }.onSuccess(onReady).onFailure { error ->
                _state.update { it.copy(error = error.message ?: "导出文件失败") }
            }
        }
    }

    /** 工作区目录（绝对路径，留空表示用默认目录） */
    fun setDirectory(directory: String) {
        viewModelScope.launch {
            try {
                repository.setDirectory(id, directory.ifBlank { null })
                loadWorkspace()
                refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
            }
        }
    }

    /** Linux 工具链开关；未安装 termex 扩展包时打开会失败并提示 */
    fun setToolchainEnabled(enabled: Boolean) {
        viewModelScope.launch {
            try {
                terminalSessionManager.closeWorkspace(state.value.workspace?.root ?: return@launch)
                repository.setToolchainEnabled(id, enabled)
                loadWorkspace()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
            }
        }
    }

    fun refreshTermexStatus() {
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) { repository.termexStatus() }
            _state.update { it.copy(termex = status) }
        }
    }

    fun setWorkspaceType(type: String) {
        viewModelScope.launch {
            try {
                repository.setWorkspaceType(id, type)
                loadWorkspace()
                refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
            }
        }
    }

    fun installRootfs(url: String) {
        if (state.value.rootfsInstalling) return
        viewModelScope.launch {
            _state.update { it.copy(rootfsInstalling = true, rootfsProgress = null) }
            try {
                repository.installRootfs(id, url) { progress ->
                    _state.update { it.copy(rootfsProgress = progress) }
                }
                loadWorkspace()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
                loadWorkspace()
            } finally {
                _state.update { it.copy(rootfsInstalling = false) }
            }
        }
    }

    fun executeTerminalCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return
        // 原子地完成「检查 running」与「置 running=true」, 避免两次快速提交并发启动两条命令
        val previous = _terminalState.getAndUpdate { state ->
            if (state.running) {
                state
            } else {
                state.copy(
                    running = true,
                    input = "",
                    history = state.history + WorkspaceTerminalEntry.Command(trimmed),
                )
            }
        }
        if (previous.running) return
        viewModelScope.launch {
            runCatching {
                repository.executeCommand(id, trimmed)
            }.onSuccess { result ->
                _terminalState.update {
                    it.copy(
                        running = false,
                        history = it.history + WorkspaceTerminalEntry.Result(result),
                    )
                }
            }.onFailure { error ->
                _terminalState.update {
                    it.copy(
                        running = false,
                        history = it.history + WorkspaceTerminalEntry.Error(error.message ?: "命令执行失败"),
                    )
                }
            }
        }
    }

    fun updateTerminalInput(input: String) {
        _terminalState.update { it.copy(input = input) }
    }

    fun clearTerminal() {
        _terminalState.update { it.copy(history = emptyList()) }
    }

    // ---- SSH ----

    fun setSshConfig(type: String, host: String?, port: Int, username: String?, remoteRoot: String?) {
        viewModelScope.launch {
            val previous = state.value.workspace
            try {
                repository.setSshConfig(id, type, host, port, username, remoteRoot)
                loadWorkspace()
                refresh()
                // 从本地切到远程：本地原目录仍然存在，但当前工作区的工具和终端访问不到
                if (previous != null && !previous.isSsh && type == WorkspaceEntity.TYPE_SSH) {
                    val path = previous.directory?.takeIf { it.isNotBlank() }
                        ?: runCatching { repository.workingDirectory(previous.id).absolutePath }.getOrNull()
                    _notice.value = buildString {
                        append("已切换到 SSH 工作区。原本地工作区「${previous.name}」")
                        if (path != null) append("（$path）")
                        append(" 中的文件仍保留在本地，但当前工作区访问不到。")
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
            }
        }
    }

    fun testSshConnection() {
        viewModelScope.launch {
            _state.update { it.copy(sshTesting = true, sshTestResult = null) }
            val result = repository.testSshConnection(id)
            // 成功时返回值是「用户名\nhome」两行，失败时是异常消息
            _state.update {
                it.copy(
                    sshTesting = false,
                    sshTestResult = result.fold(
                        onSuccess = { info -> "连接成功：${info.replace("\n", " · ")}" },
                        onFailure = { error -> "连接失败：${error.message ?: error::class.simpleName}" },
                    ),
                )
            }
        }
    }

    /** 首次配置命令；由界面负责复制到剪贴板 */
    /** 首次配置命令；由界面按目标系统选择 Termux / Linux */
    suspend fun sshSetupCommand(environment: SshEnvironment): Result<String> =
        repository.sshSetupCommand(id, environment)

    /** 通道断开后的重开命令 */
    suspend fun sshReconnectCommand(environment: SshEnvironment): Result<String> =
        repository.sshReconnectCommand(id, environment)

    /** 只导入公钥的命令（sshd 已在运行，只差授权时用） */
    suspend fun sshImportKeyCommand(): Result<String> =
        repository.sshImportKeyCommand(id)

    private fun loadWorkspace() {
        viewModelScope.launch {
            val workspace = repository.getById(id)
            val targetDir = workspace?.let {
                runCatching { repository.workingDirectory(it.id) }.getOrNull()
            }
            val sshAvailable = withContext(Dispatchers.IO) { repository.isSshAvailable() }
            _state.update {
                it.copy(workspace = workspace, workingDir = targetDir, sshAvailable = sshAvailable)
            }
        }
    }
}

data class WorkspaceDetailState(
    val workspace: WorkspaceEntity? = null,
    /** 工作区实际目录（可能是自定义目录或默认 files 目录） */
    val workingDir: File? = null,
    /** termex 扩展包检测结果，决定「Linux 工具链」开关是否可用 */
    val termex: TermexStatus? = null,
    val path: String = "",
    val entries: List<WorkspaceFileEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val exporting: Boolean = false,
    val exportCompleted: Int = 0,
    val exportTotal: Int = 0,
    val exportResult: String? = null,
    /** SSH 客户端是否可用（依赖 termex 工具链里的 ssh） */
    val sshAvailable: Boolean = false,
    val sshTesting: Boolean = false,
    val sshTestResult: String? = null,
    val rootfsInstalling: Boolean = false,
    val rootfsProgress: RootfsInstallProgress? = null,
)

data class WorkspaceTerminalState(
    val input: String = "",
    val running: Boolean = false,
    val history: List<WorkspaceTerminalEntry> = emptyList(),
)

sealed interface WorkspaceTerminalEntry {
    data class Command(val command: String) : WorkspaceTerminalEntry
    data class Result(val result: WorkspaceCommandResult) : WorkspaceTerminalEntry
    data class Error(val message: String) : WorkspaceTerminalEntry
}
