package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.SshJumpHostDraft
import me.rerere.rikkahub.data.model.SshWorkspaceDraft
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.workspace.ssh.SshAuthType
import me.rerere.workspace.ssh.SshHostKey
import me.rerere.workspace.ssh.SshProbeResult
import me.rerere.workspace.SshEnvironment
import me.rerere.workspace.SshTarget

class WorkspaceSshEditorVM(
    private val id: String?,
    private val repository: WorkspaceRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(WorkspaceSshEditorState(loading = id != null))
    val state = _state.asStateFlow()

    val isNew: Boolean = id == null

    init {
        if (id != null) {
            viewModelScope.launch {
                val workspace = repository.getById(id)
                val settings = workspace?.sshSettings()
                _state.update { state ->
                    if (workspace == null) {
                        state.copy(
                            loading = false,
                            error = SshEditorError.Resource(R.string.workspace_ssh_editor_not_found)
                        )
                    } else {
                        state.copy(
                            loading = false,
                            name = workspace.name,
                            host = settings?.host ?: workspace.sshHost.orEmpty(),
                            port = (settings?.port ?: workspace.sshPort).toString(),
                            username = settings?.username ?: workspace.sshUsername.orEmpty(),
                            authType = SshAuthType.PRIVATE_KEY,
                            remoteDir = settings?.remoteDir ?: workspace.sshRoot.orEmpty(),
                            hostKey = settings?.hostKey,
                            hasSavedPassword = false,
                            hasSavedPrivateKey = settings?.encryptedPrivateKey != null,
                            jumpHost = settings?.jumpHost?.let { jump ->
                                JumpHostForm(
                                    enabled = true,
                                    host = jump.host,
                                    port = jump.port.toString(),
                                    username = jump.username,
                                    authType = jump.authType,
                                    hostKey = jump.hostKey,
                                    hasSavedPassword = jump.encryptedPassword != null,
                                    hasSavedPrivateKey = jump.encryptedPrivateKey != null,
                                )
                            } ?: JumpHostForm(),
                        )
                    }
                }
            }
        }
    }

    fun update(transform: (WorkspaceSshEditorState) -> WorkspaceSshEditorState) {
        _state.update { old ->
            // 测试和保存针对的是开始时的表单快照, 期间不接受修改
            if (old.busy) return@update old
            var new = transform(old)
            // 固定的主机密钥属于原来的地址, 地址变了需重新探测
            val jumpChanged = new.jumpHost.enabled && old.jumpHost.enabled &&
                (new.jumpHost.host.trim() != old.jumpHost.host.trim() || new.jumpHost.port != old.jumpHost.port)
            if (jumpChanged) {
                new = new.copy(jumpHost = new.jumpHost.copy(hostKey = null), probeResult = null)
            }
            // 经跳板机时目标地址由跳板机解析, 开关跳板或换了跳板, 同一个地址也可能是另一台机器
            if (
                new.host.trim() != old.host.trim() || new.port != old.port ||
                new.jumpHost.enabled != old.jumpHost.enabled || jumpChanged
            ) {
                new = new.copy(hostKey = null, probeResult = null)
            }
            new
        }
    }

    fun testConnection() = runProbe(saveAfter = false)

    /** 保存前测试连接并自动记录首次出现的主机密钥; 连接失败时询问是否仍然保存 */
    fun save() = runProbe(saveAfter = true)

    /** 保存测试失败的那份配置 */
    fun saveAnyway() {
        val draft = state.value.saveAnywayDraft ?: return
        _state.update { it.copy(error = null, saveAnywayDraft = null) }
        persist(draft)
    }

    fun dismissError() {
        _state.update { it.copy(error = null, saveAnywayDraft = null) }
    }

    suspend fun setupCommand(environment: SshEnvironment): Result<String> =
        commandDraft().fold(
            onSuccess = { repository.sshSetupCommand(it, environment) },
            onFailure = { Result.failure(it) },
        )

    suspend fun reconnectCommand(environment: SshEnvironment): Result<String> =
        commandDraft().fold(
            onSuccess = { repository.sshReconnectCommand(it, environment) },
            onFailure = { Result.failure(it) },
        )

    suspend fun importPublicKeyCommand(): Result<String> = repository.sshImportKeyCommand()

    private fun runProbe(saveAfter: Boolean) {
        val current = state.value
        if (current.busy) return
        val draft = current.toDraftOrNull() ?: run {
            val message = if (current.isTargetValid()) {
                R.string.workspace_ssh_editor_missing_jump_fields
            } else {
                R.string.workspace_ssh_editor_missing_fields
            }
            _state.update { it.copy(error = SshEditorError.Resource(message)) }
            return
        }
        _state.update { it.copy(testing = true, error = null, saveAnywayDraft = null) }
        viewModelScope.launch {
            try {
                val result = repository.probeSsh(id, draft)
                // 没填工作目录时默认用远程用户的主目录
                val tested = draft.copy(
                    remoteDir = draft.remoteDir.ifBlank { result.homeDir },
                    hostKey = draft.hostKey ?: result.hostKey,
                    jumpHost = draft.jumpHost?.copy(hostKey = draft.jumpHost.hostKey ?: result.jumpHostKey),
                )
                _state.update {
                    it.copy(
                        testing = false,
                        probeResult = result,
                        remoteDir = tested.remoteDir,
                        hostKey = tested.hostKey,
                        jumpHost = it.jumpHost.copy(hostKey = tested.jumpHost?.hostKey),
                    )
                }
                if (saveAfter) persist(tested)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        testing = false,
                        probeResult = null,
                        error = SshEditorError.Message(e.message ?: e.javaClass.simpleName),
                        saveAnywayDraft = draft.takeIf { saveAfter },
                    )
                }
            }
        }
    }

    private fun persist(draft: SshWorkspaceDraft) {
        if (draft.remoteDir.isBlank()) {
            _state.update { it.copy(error = SshEditorError.Resource(R.string.workspace_ssh_editor_missing_remote_dir)) }
            return
        }
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                repository.saveSsh(id, draft)
                _state.update { it.copy(saving = false, saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        saving = false,
                        error =
                        e.message?.let(SshEditorError::Message)
                            ?: SshEditorError.Resource(R.string.workspace_ssh_editor_save_failed)
                    )
                }
            }
        }
    }

    private fun WorkspaceSshEditorState.isTargetValid(): Boolean =
        port.toPortOrNull() != null && host.isNotBlank() && username.isNotBlank()

    private fun WorkspaceSshEditorState.toDraftOrNull(): SshWorkspaceDraft? {
        val port = port.toPortOrNull() ?: return null
        if (host.isBlank() || username.isBlank()) return null
        val jump = if (jumpHost.enabled) {
            jumpHost.toDraftOrNull() ?: return null
        } else {
            null
        }
        return SshWorkspaceDraft(
            name = name,
            host = host,
            port = port,
            username = username,
            authType = SshAuthType.PRIVATE_KEY,
            remoteDir = remoteDir.trim(),
            hostKey = hostKey,
            jumpHost = jump,
        )
    }

    private fun JumpHostForm.toDraftOrNull(): SshJumpHostDraft? {
        val port = port.toPortOrNull() ?: return null
        if (host.isBlank() || username.isBlank()) return null
        return SshJumpHostDraft(
            host = host,
            port = port,
            username = username,
            authType = SshAuthType.PRIVATE_KEY,
            hostKey = hostKey,
        )
    }

    private fun commandDraft(): Result<SshWorkspaceDraft> {
        val current = state.value
        val port = current.port.toPortOrNull()
        if (current.host.isBlank() || port == null) {
            return Result.failure(IllegalArgumentException("请填写有效的主机和端口"))
        }
        return Result.success(
            SshWorkspaceDraft(
                name = current.name,
                host = current.host.trim(),
                port = port,
                username = current.username.trim(),
                remoteDir = current.remoteDir.trim(),
                hostKey = current.hostKey,
            )
        )
    }

    private fun String.toPortOrNull(): Int? = trim().toIntOrNull()?.takeIf { it in 1..65535 }

}

data class WorkspaceSshEditorState(
    val loading: Boolean = false,
    val name: String = "",
    val host: String = "",
    val port: String = SshTarget.DEFAULT_PORT.toString(),
    val username: String = "",
    val authType: SshAuthType = SshAuthType.PRIVATE_KEY,
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val remoteDir: String = "",
    val hostKey: SshHostKey? = null,
    // 编辑已有工作区时, 已保存的凭据可以留空沿用
    val hasSavedPassword: Boolean = false,
    val hasSavedPrivateKey: Boolean = false,
    val jumpHost: JumpHostForm = JumpHostForm(),
    val testing: Boolean = false,
    val saving: Boolean = false,
    val probeResult: SshProbeResult? = null,
    val error: SshEditorError? = null,
    /** 保存前测试失败的配置, 用户可以选择仍然保存它 */
    val saveAnywayDraft: SshWorkspaceDraft? = null,
    val saved: Boolean = false,
) {
    val busy: Boolean
        get() = loading || testing || saving

    val canSaveAnyway: Boolean
        get() = saveAnywayDraft != null
}

/** 跳板机表单; 关掉开关时保留填过的内容, 保存时不写入 */
data class JumpHostForm(
    val enabled: Boolean = false,
    val host: String = "",
    val port: String = "22",
    val username: String = "",
    val authType: SshAuthType = SshAuthType.PRIVATE_KEY,
    val password: String = "",
    val privateKey: String = "",
    val passphrase: String = "",
    val hostKey: SshHostKey? = null,
    val hasSavedPassword: Boolean = false,
    val hasSavedPrivateKey: Boolean = false,
)

/** 表单自己的提示用字符串资源, 连接和保存失败时直接显示异常信息 */
sealed interface SshEditorError {
    data class Resource(@StringRes val id: Int) : SshEditorError

    data class Message(val text: String) : SshEditorError
}
